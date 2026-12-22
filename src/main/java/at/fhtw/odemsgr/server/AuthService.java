package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

public class AuthService {
    private static final Path USERS_FILE = Path.of("data", "users.txt");

    public static void handleLogin(SystemMessage msg, ClientHandler client) {
        String user = msg.getSender();
        String password = msg.getInfo();
        if (client.getUsername() != null) {
            reply(client, "Already logged in on this connection");
            return;
        }
        if (user == null || user.isBlank() || user.contains(";") || user.contains("\n") || user.contains("\r")
                || password == null || password.isEmpty()) {
            reply(client, "Username and password required");
            return;
        }

        // A live send must not overtake older messages during this user's login.
        synchronized (OfflineQueue.lockFor(user)) {
            String error = checkLogin(user, password);
            if (!reply(client, error) || error != null) {
                return;
            }
            client.setUsername(user);
            ServerMain.addClient(user, client);
            ServerMain.broadcastContacts();
            GroupService.sendGroupsTo(client);
            MessageDelivery.replay(client);
        }
    }

    private static boolean reply(ClientHandler client, String error) {
        return client.trySend(new SystemMessage(MessageType.LOGIN, "SERVER",
                error == null ? "OK" : error, error == null, null));
    }

    static synchronized boolean isRegistered(String user) throws IOException {
        String[] entry = findUser(user);
        return entry != null && user.equals(entry[0]);
    }

    private static synchronized String checkLogin(String user, String password) {
        if (ServerMain.getClient(user) != null) {
            return "User is already logged in";
        }
        try {
            String[] entry = findUser(user);
            if (entry == null) {
                register(user, password);
                return null;
            }
            if (!entry[0].equals(user)) {
                return "Username already taken";
            }
            return hash(entry[1], password).equals(entry[2]) ? null : "Wrong password";
        } catch (IOException e) {
            System.err.println("Could not access user file: " + e.getMessage());
            return "Server error";
        }
    }

    private static String[] findUser(String user) throws IOException {
        if (!Files.exists(USERS_FILE)) {
            return null;
        }
        for (String line : Files.readAllLines(USERS_FILE)) {
            String[] parts = line.split(";");
            if (parts.length == 3 && parts[0].equalsIgnoreCase(user)) {
                return parts;
            }
        }
        return null;
    }

    private static void register(String user, String password) throws IOException {
        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = HexFormat.of().formatHex(saltBytes);

        Files.createDirectories(USERS_FILE.getParent());
        Files.writeString(USERS_FILE, user + ";" + salt + ";" + hash(salt, password) + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static String hash(String salt, String password) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((salt + password).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
