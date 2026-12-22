package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.GroupMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.File;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class GroupIntegrationTest {
    private static final long TIMEOUT_MS = 5000;
    private static final String PASSWORD = "secret123";

    private static final List<Client> clients = new ArrayList<>();
    private static Process server;

    private static class Client {
        private final ServerConnection connection = new ServerConnection();
        private final BlockingQueue<SystemMessage> logins = new LinkedBlockingQueue<>();
        private final BlockingQueue<SystemMessage> errors = new LinkedBlockingQueue<>();
        private final BlockingQueue<GroupMessage> updates = new LinkedBlockingQueue<>();
        private final BlockingQueue<TextMessage> texts = new LinkedBlockingQueue<>();
        private final String name;

        private Client(String name) {
            this.name = name;
        }

        private void onMessage(Message msg) {
            switch (msg.getType()) {
                case LOGIN -> logins.offer((SystemMessage) msg);
                case ERROR -> errors.offer((SystemMessage) msg);
                case TEXT -> texts.offer((TextMessage) msg);
                case GROUP_UPDATE -> updates.offer((GroupMessage) msg);
                default -> {
                }
            }
        }

        private void send(MessageType type, String group, String member) {
            connection.send(new GroupMessage(type, name, group, member));
        }
    }

    public static void main(String[] args) {
        Path dir = null;
        int exitCode = 1;
        try {
            dir = Files.createTempDirectory("odemsgr-group-test");
            int port = freePort();
            server = startServer(dir, port);

            Client alice = login("alice", port);
            Client bob = login("bob", port);
            Client carol = login("carol", port);

            alice.send(MessageType.GROUP_CREATE, "team", null);
            GroupMessage created = awaitUpdate(alice, "team", List.of("alice"));
            check("alice".equals(created.getAdmin()), "Creator should be admin");

            alice.send(MessageType.GROUP_CREATE, "team", null);
            awaitError(alice, "Group name already taken");
            alice.send(MessageType.GROUP_CREATE, "two\nlines", null);
            awaitError(alice, "Invalid group name");

            alice.send(MessageType.GROUP_ADD, "team", "bob");
            awaitUpdate(alice, "team", List.of("alice", "bob"));
            awaitUpdate(bob, "team", List.of("alice", "bob"));

            bob.send(MessageType.GROUP_ADD, "team", "carol");
            awaitError(bob, "Only the admin can do that");
            bob.send(MessageType.GROUP_REMOVE, "team", "alice");
            awaitError(bob, "Only the admin can do that");

            alice.send(MessageType.GROUP_ADD, "team", "carol");
            for (Client client : List.of(alice, bob, carol)) {
                awaitUpdate(client, "team", List.of("alice", "bob", "carol"));
            }

            alice.connection.send(new TextMessage("alice", "team", "hello", true));
            awaitText(bob, "alice", "team", "hello", true);
            awaitText(carol, "alice", "team", "hello", true);

            alice.send(MessageType.GROUP_REMOVE, "team", "carol");
            for (Client client : List.of(alice, bob, carol)) {
                awaitUpdate(client, "team", List.of("alice", "bob"));
            }
            checkRemoval(alice, bob, carol);
            carol.send(MessageType.GROUP_ADD, "team", "carol");
            awaitError(carol, "Group not found");

            restartServer(dir, port);

            Client aliceAgain = login("alice", port);
            awaitUpdate(aliceAgain, "team", List.of("alice", "bob"));

            Client carolAgain = login("carol", port);
            carolAgain.send(MessageType.GROUP_CREATE, "solo", null);
            awaitUpdate(carolAgain, "solo", List.of("carol"));

            Path groupsFile = dir.resolve("data").resolve("groups.txt");
            Path blockedTempFile = dir.resolve("data").resolve("groups.txt.tmp");
            Files.createDirectory(blockedTempFile);
            String savedGroups = Files.readString(groupsFile);
            aliceAgain.send(MessageType.GROUP_REMOVE, "team", "bob");
            awaitError(aliceAgain, "Group change could not be saved");
            aliceAgain.send(MessageType.GROUP_CREATE, "unsaved", null);
            awaitError(aliceAgain, "Group change could not be saved");
            Client bobAgain = login("bob", port);
            awaitUpdate(bobAgain, "team", List.of("alice", "bob"));
            check(savedGroups.equals(Files.readString(groupsFile)), "Failed save should not change groups.txt");
            Files.delete(blockedTempFile);

            String damagedGroups = savedGroups + "damaged line" + System.lineSeparator();
            Files.writeString(groupsFile, damagedGroups);
            restartServer(dir, port);
            Client aliceDamaged = login("alice", port);
            awaitUpdate(aliceDamaged, "team", List.of("alice", "bob"));
            aliceDamaged.send(MessageType.GROUP_CREATE, "other", null);
            awaitError(aliceDamaged, "Group change could not be saved");
            check(damagedGroups.equals(Files.readString(groupsFile)), "Damaged groups.txt should not be overwritten");

            System.out.println("ALL GROUP INTEGRATION TESTS PASSED");
            exitCode = 0;
        } catch (Exception | AssertionError e) {
            System.err.println("GROUP INTEGRATION TEST FAILED: " + e.getMessage());
            e.printStackTrace(System.err);
        } finally {
            disconnectAll();
            if (server != null) {
                server.destroy();
            }
            deleteDir(dir);
        }
        System.exit(exitCode);
    }

    private static void checkRemoval(Client alice, Client bob, Client carol) throws InterruptedException {
        // Each direct message follows a group send on the same connection, so no sleeps are needed.
        carol.connection.send(new TextMessage("carol", "team", "blocked", true));
        carol.connection.send(new TextMessage("carol", "alice", "private"));
        awaitText(alice, "carol", "alice", "private", false);

        bob.connection.send(new TextMessage("bob", "team", "members only", true));
        bob.connection.send(new TextMessage("bob", "carol", "still private"));
        awaitText(alice, "bob", "team", "members only", true);
        awaitText(carol, "bob", "carol", "still private", false);
        check(bob.texts.isEmpty(), "Unexpected echo, duplicate or text from a removed member");
    }

    private static void awaitText(Client client, String sender, String receiver, String text, boolean group)
            throws InterruptedException {
        TextMessage msg = poll(client.texts, "TEXT for " + client.name);
        check(sender.equals(msg.getSender()) && receiver.equals(msg.getReceiver())
                        && text.equals(msg.getText()) && group == msg.isGroup(),
                "Unexpected text for " + client.name + ": " + msg.formatForLog());
    }

    private static Process startServer(Path dir, int port) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator));
        return new ProcessBuilder(java, "-cp", classPath,
                "at.fhtw.odemsgr.server.ServerMain", String.valueOf(port))
                .directory(dir.toFile())
                .inheritIO()
                .start();
    }

    private static void restartServer(Path dir, int port) throws IOException, InterruptedException {
        disconnectAll();
        server.destroy();
        server.waitFor();
        server = startServer(dir, port);
    }

    private static Client login(String name, int port) throws IOException, InterruptedException {
        Client client = new Client(name);
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (true) {
            try {
                client.connection.connect("localhost", port, client::onMessage, null, Runnable::run);
                break;
            } catch (IOException e) {
                if (System.currentTimeMillis() > deadline) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
        clients.add(client);
        client.connection.send(new SystemMessage(MessageType.LOGIN, name, PASSWORD, true, null));
        SystemMessage response = poll(client.logins, "LOGIN response for " + name);
        check(response.isSuccess(), "Login failed for " + name + ": " + response.getInfo());
        return client;
    }

    private static GroupMessage awaitUpdate(Client client, String group, List<String> members)
            throws InterruptedException {
        GroupMessage update = poll(client.updates, "GROUP_UPDATE for " + client.name);
        check(group.equals(update.getGroup()) && members.equals(update.getMembers()),
                client.name + " expected " + group + " " + members + " but got " + update.formatForLog());
        return update;
    }

    private static void awaitError(Client client, String info) throws InterruptedException {
        SystemMessage error = poll(client.errors, "ERROR for " + client.name);
        check(info.equals(error.getInfo()), client.name + " expected error '" + info + "' but got '" + error.getInfo() + "'");
    }

    private static <T> T poll(BlockingQueue<T> queue, String label) throws InterruptedException {
        T value = queue.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        check(value != null, "Timed out waiting for " + label);
        return value;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void disconnectAll() {
        for (Client client : clients) {
            client.connection.disconnect();
        }
        clients.clear();
    }

    private static void deleteDir(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException e) {
            System.err.println("Could not delete temp dir: " + e.getMessage());
        }
    }
}
