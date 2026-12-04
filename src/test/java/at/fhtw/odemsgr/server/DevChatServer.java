package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Standalone F1 stub server for testing Real-Time 1:1 Chat (F2) without modifying AuthService.
 */
public class DevChatServer {
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private Thread acceptThread;
    private final List<DevClientHandler> activeHandlers = Collections.synchronizedList(new ArrayList<>());

    public int start(int port) throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;
        int boundPort = serverSocket.getLocalPort();

        acceptThread = new Thread(() -> {
            while (running) {
                try {
                    Socket socket = serverSocket.accept();
                    DevClientHandler handler = new DevClientHandler(socket, activeHandlers);
                    activeHandlers.add(handler);
                    Thread t = new Thread(handler, "DevChatServer-Client");
                    t.setDaemon(true);
                    t.start();
                } catch (IOException e) {
                    if (running) {
                        System.err.println("[DEV-SERVER] Accept error: " + e.getMessage());
                    }
                }
            }
        }, "DevChatServer-Accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        return boundPort;
    }

    public void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        List<DevClientHandler> snapshot;
        synchronized (activeHandlers) {
            snapshot = new ArrayList<>(activeHandlers);
            activeHandlers.clear();
        }
        for (DevClientHandler handler : snapshot) {
            handler.closeSocket();
        }
    }

    public void awaitTermination() throws InterruptedException {
        if (acceptThread != null) {
            acceptThread.join();
        }
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 5555;
        DevChatServer server = new DevChatServer();
        int boundPort = server.start(port);
        System.out.println("DevChatServer (F1 stub) started on port " + boundPort);
        server.awaitTermination();
    }

    static class DevClientHandler extends ClientHandler {
        private final Socket clientSocket;
        private final List<DevClientHandler> activeHandlers;
        private ObjectOutputStream out;
        private ObjectInputStream in;

        DevClientHandler(Socket socket, List<DevClientHandler> activeHandlers) {
            super(socket);
            this.clientSocket = socket;
            this.activeHandlers = activeHandlers;
        }

        @Override
        public void run() {
            try {
                out = new ObjectOutputStream(clientSocket.getOutputStream());
                out.flush();
                in = new ObjectInputStream(clientSocket.getInputStream());

                while (!clientSocket.isClosed()) {
                    Message msg = (Message) in.readObject();
                    switch (msg.getType()) {
                        case LOGIN -> handleDevLogin((SystemMessage) msg);
                        case TEXT -> ChatService.handleText((TextMessage) msg);
                        default -> { }
                    }
                }
            } catch (IOException | ClassNotFoundException ignored) {
            } finally {
                cleanup();
            }
        }

        private void handleDevLogin(SystemMessage msg) {
            String user = msg.getSender();
            if (user == null || user.isBlank()) {
                return;
            }
            setUsername(user);
            ServerMain.addClient(user, this);
            System.out.println("[DEV-SERVER] User logged in: " + user);
            broadcastContacts();
        }

        private void cleanup() {
            activeHandlers.remove(this);
            String user = getUsername();
            if (user != null) {
                ServerMain.removeClient(user);
                System.out.println("[DEV-SERVER] User disconnected: " + user);
                broadcastContacts();
            }
            closeSocket();
        }

        private void broadcastContacts() {
            ServerMain.broadcast(new SystemMessage(
                    MessageType.CONTACT_LIST,
                    "SERVER",
                    "OK",
                    true,
                    ServerMain.getOnlineUsernames()
            ));
        }

        void closeSocket() {
            if (clientSocket != null && !clientSocket.isClosed()) {
                try {
                    clientSocket.close();
                } catch (IOException ignored) {
                }
            }
        }

        @Override
        public synchronized void send(Message msg) {
            if (out == null || clientSocket.isClosed()) {
                return;
            }
            try {
                out.writeObject(msg);
                out.flush();
                out.reset();
            } catch (IOException e) {
                System.err.println("[DEV-SERVER] Send error: " + e.getMessage());
            }
        }
    }
}
