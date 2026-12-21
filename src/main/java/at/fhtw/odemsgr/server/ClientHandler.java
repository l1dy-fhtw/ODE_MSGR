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
                    case LOGIN -> {
                        AuthService.handleLogin((SystemMessage) msg, this);
                        GroupService.sendGroupsTo(this);
                    }
                    case TEXT -> {
                        if (username != null && username.equals(msg.getSender())) {
                            ChatService.handleText((TextMessage) msg);
                        }
                    }
                    case IMAGE -> {
                        if (username != null && username.equals(msg.getSender())) {
                            MediaService.handleImage((ImageMessage) msg);
                        }
                    }
                    case GROUP_CREATE, GROUP_ADD, GROUP_REMOVE -> GroupService.handle((GroupMessage) msg, this);
                }
            }
        } catch (IOException | ClassNotFoundException e) {
            if (username != null) {
                ServerMain.removeClient(username);
                ServerMain.broadcastContacts();
            }
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                System.err.println("Could not close client socket: " + e.getMessage());
            }
        }
    }

    public synchronized void send(Message msg) {
        try {
            out.writeObject(msg);
            out.flush();
            out.reset();
        } catch (IOException e) {
            System.err.println("Send error: " + e.getMessage());
        }
    }

    public void setUsername(String username) { this.username = username; }
    public String getUsername() { return username; }
}
