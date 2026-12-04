package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.Message;
import javafx.application.Platform;
import javafx.concurrent.Service;
import javafx.concurrent.Task;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.Socket;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public class ServerConnection {
    private Socket socket;
    private ObjectOutputStream out;
    private ObjectInputStream in;
    private ExecutorService sendExecutor;
    private Service<Void> listenerService;
    private volatile boolean connected = false;
    private volatile boolean intentionalDisconnect = false;

    private void openConnection(String host, int port) throws IOException {
        socket = new Socket(host, port);
        out = new ObjectOutputStream(socket.getOutputStream());
        out.flush();
        in = new ObjectInputStream(socket.getInputStream());
        sendExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ServerConnection-Sender");
            t.setDaemon(true);
            return t;
        });
        connected = true;
    }

    private void readLoop(Consumer<Message> onMessageReceived, Executor dispatcher)
            throws IOException, ClassNotFoundException {
        // Dispatch each incoming message via Platform.runLater instead of Task.updateValue(...)
        // because updateValue coalesces and drops intermediate values under burst traffic.
        while (connected) {
            Message msg = (Message) in.readObject();
            if (onMessageReceived != null) {
                dispatcher.execute(() -> onMessageReceived.accept(msg));
            }
        }
    }

    private class ListenerService extends Service<Void> {
        private final String host;
        private final int port;
        private final Consumer<Message> onMessageReceived;
        private final Runnable onConnected;

        private ListenerService(String host, int port,
                                Consumer<Message> onMessageReceived,
                                Runnable onConnected) {
            this.host = host;
            this.port = port;
            this.onMessageReceived = onMessageReceived;
            this.onConnected = onConnected;
        }

        @Override
        protected Task<Void> createTask() {
            return new Task<>() {
                @Override
                protected Void call() throws Exception {
                    openConnection(host, port);
                    if (isCancelled()) {
                        closeResources();
                        return null;
                    }
                    if (onConnected != null) {
                        Platform.runLater(onConnected);
                    }
                    readLoop(onMessageReceived, Platform::runLater);
                    return null;
                }
            };
        }
    }

    public void connectAsync(String host, int port,
                             Consumer<Message> onMessageReceived,
                             Runnable onConnected,
                             Consumer<String> onDisconnect) {
        if (connected) {
            disconnect();
        }
        intentionalDisconnect = false;
        ListenerService service = new ListenerService(host, port, onMessageReceived, onConnected);
        listenerService = service;
        service.setOnFailed(e -> {
            if (listenerService != service) {
                return;
            }
            boolean wasIntentional = intentionalDisconnect;
            closeResources();
            if (!wasIntentional && onDisconnect != null) {
                Throwable ex = e.getSource().getException();
                String message = (ex != null && ex.getMessage() != null && !ex.getMessage().isBlank())
                        ? ex.getMessage()
                        : "Disconnected from server";
                onDisconnect.accept(message);
            }
        });
        service.setOnSucceeded(e -> {
            if (listenerService != service) {
                return;
            }
            boolean shouldNotify = connected && !intentionalDisconnect;
            closeResources();
            if (shouldNotify && onDisconnect != null) {
                onDisconnect.accept("Disconnected from server");
            }
        });
        service.start();
    }

    public void connect(String host, int port, Consumer<Message> onMessageReceived) throws IOException {
        connect(host, port, onMessageReceived, null, Platform::runLater);
    }

    public void connect(String host, int port,
                        Consumer<Message> onMessageReceived,
                        Runnable onDisconnect,
                        Executor callbackDispatcher) throws IOException {
        intentionalDisconnect = false;
        openConnection(host, port);
        Executor dispatcher = callbackDispatcher != null ? callbackDispatcher : Runnable::run;

        Thread listener = new Thread(() -> {
            try {
                readLoop(onMessageReceived, dispatcher);
            } catch (IOException | ClassNotFoundException e) {
                if (connected && !intentionalDisconnect && onDisconnect != null) {
                    dispatcher.execute(onDisconnect);
                }
            } finally {
                closeResources();
            }
        }, "ServerConnection-Listener");
        listener.setDaemon(true);
        listener.start();
    }

    public void send(Message msg) {
        if (msg == null || !connected || sendExecutor == null || sendExecutor.isShutdown()) {
            return;
        }
        try {
            sendExecutor.execute(() -> {
                if (!connected) {
                    return;
                }
                try {
                    out.writeObject(msg);
                    out.flush();
                    out.reset();
                } catch (IOException e) {
                    System.err.println("Could not send message: " + e.getMessage());
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    public boolean isConnected() {
        return connected;
    }

    public void disconnect() {
        intentionalDisconnect = true;
        closeResources();
        if (listenerService != null && Platform.isFxApplicationThread()) {
            listenerService.cancel();
        }
    }

    private void closeResources() {
        connected = false;
        if (sendExecutor != null) {
            sendExecutor.shutdownNow();
        }
        if (socket != null && !socket.isClosed()) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
