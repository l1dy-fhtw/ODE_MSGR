package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.*;

public class ServerMain {
    private static final Map<String, ClientHandler> clients = new HashMap<>();

    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 5555;
        ChatService.setGroupMembersResolver(GroupService::getMembers);
        try (ServerSocket serverSocket = new ServerSocket(port)) {
            System.out.println("ODE_MSGR Server started on port " + port);
            while (true) {
                Socket socket = serverSocket.accept();
                new Thread(new ClientHandler(socket)).start();
            }
        } catch (IOException e) {
            System.err.println("Server error: " + e.getMessage());
        }
    }

    public static synchronized void addClient(String username, ClientHandler handler) { clients.put(username, handler); }
    public static synchronized void removeClient(String username) { clients.remove(username); }
    public static synchronized ClientHandler getClient(String username) { return clients.get(username); }
    public static synchronized List<String> getOnlineUsernames() { return new ArrayList<>(clients.keySet()); }

    public static synchronized void broadcast(Message msg) {
        for (ClientHandler client : clients.values()) {
            client.send(msg);
        }
    }

    static synchronized void broadcastContacts() {
        broadcast(new SystemMessage(MessageType.CONTACT_LIST, "SERVER", "OK", true, getOnlineUsernames()));
    }
}
