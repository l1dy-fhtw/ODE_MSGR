package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.Message;
import javafx.application.Platform;
import java.io.*;
import java.net.Socket;
import java.util.function.Consumer;

public class ServerConnection {
    private ObjectOutputStream out;
    private ObjectInputStream in;

    public void connect(String host, int port, Consumer<Message> onMessageReceived) throws IOException {
        Socket socket = new Socket(host, port);
        out = new ObjectOutputStream(socket.getOutputStream());
        out.flush();
        in = new ObjectInputStream(socket.getInputStream());

        Thread listener = new Thread(() -> {
            try {
                while (true) {
                    Message msg = (Message) in.readObject();
                    Platform.runLater(() -> onMessageReceived.accept(msg));
                }
            } catch (Exception e) {
                System.out.println("Disconnected from server.");
            }
        });
        listener.setDaemon(true);
        listener.start();
    }

    public void send(Message msg) {
        try {
            out.writeObject(msg);
            out.flush();
        } catch (IOException e) {
            System.err.println("Could not send message: " + e.getMessage());
        }
    }
}
