package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.*;
import java.io.*;
import java.net.Socket;

public class ClientHandler implements Runnable {
    private final Socket socket;
    private ObjectOutputStream out;
    private ObjectInputStream in;
    private String username;

    public ClientHandler(Socket socket) {
        this.socket = socket;
    }

    @Override
    public void run() {
        try {
            out = new ObjectOutputStream(socket.getOutputStream());
            out.flush();
            in = new ObjectInputStream(socket.getInputStream());

            while (true) {
                Message msg = (Message) in.readObject();
                switch (msg.getType()) {
                    case LOGIN -> AuthService.handleLogin((SystemMessage) msg, this); // [PP1 - F1]
                    case TEXT -> ChatService.handleText((TextMessage) msg);            // [PP1 - F2]
                    // PP2–PP4: Add new cases calling new *Service classes here
                }
            }
        } catch (IOException | ClassNotFoundException e) {
            if (username != null) {
                ServerMain.removeClient(username);
                ServerMain.broadcastContacts();
            }
        }
    }

    public synchronized void send(Message msg) {
        try {
            out.writeObject(msg);
            out.flush();
        } catch (IOException e) {
            System.err.println("Send error: " + e.getMessage());
        }
    }

    public void setUsername(String username) { this.username = username; }
    public String getUsername() { return username; }
}
