package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.client.FileStorage;
import at.fhtw.odemsgr.model.*;

import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** OfflineQueueTest runs each phase in a separate JVM with the same temporary data directory. */
final class OfflineDeliveryIntegrationTest {
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");

    static void sendWhileOffline() throws Exception {
        ChatService.setGroupMembersResolver(GroupService::getMembers);
        try (Peer alice = new Peer("Alice")) {
            alice.login("alice-pass", true);
            try (Peer bob = new Peer("Bob")) {
                bob.login("bob-pass", true);
                for (String group : List.of("Team", "Former")) {
                    alice.group(MessageType.GROUP_CREATE, group, null);
                    alice.group(MessageType.GROUP_ADD, group, "Bob");
                }
            }
            check(ServerMain.getClient("Bob") == null, "Bob is still connected");

            // Timestamps intentionally run backwards. The queue must preserve send order.
            alice.send(new TextMessage("Alice", "Bob", "first", 500));
            alice.send(new ImageMessage("Alice", "Bob", "direct.png", PNG, false, 400));
            alice.send(new TextMessage("Alice", "Former", "private group", true));
            alice.send(new ImageMessage("Alice", "Former", "removed.png", PNG, true));
            alice.send(new TextMessage("Alice", "Team", "shared", true, 300));
            alice.send(new ImageMessage("Alice", "Team", "group.png", PNG, true, 200));
            alice.send(new TextMessage("Alice", "Bob", "last", 100));
            alice.send(new TextMessage("Alice", "Unknown", "not registered"));
            alice.group(MessageType.GROUP_REMOVE, "Former", "Bob");
            check(OfflineQueue.drain("Unknown", msg -> true) == 0, "Queued for an unknown account");
        }
    }

    static void loginAfterRestart() throws Exception {
        try (Peer bob = new Peer("Bob")) {
            bob.login("wrong", false);
            bob.login("bob-pass", true);
            ChatService.handleText(new TextMessage("Alice", "Bob", "live"));
            check(bob.in.readObject() instanceof GroupMessage update && "Team".equals(update.getGroup()),
                    "Expected the current group before offline messages");
            check(bob.next() instanceof TextMessage text && !text.isGroup()
                    && text.getText().equals("first") && text.getTimestamp() == 500, "First DM");
            ImageMessage dm = (ImageMessage) bob.next();
            check(!dm.isGroup() && dm.getFileName().equals("direct.png")
                    && Arrays.equals(dm.getImageBytes(), PNG), "Direct image");
            check(bob.next() instanceof TextMessage text && text.isGroup()
                    && text.getReceiver().equals("Team") && text.getText().equals("shared"), "Group text");
            check(bob.next() instanceof ImageMessage img && img.isGroup()
                    && img.getReceiver().equals("Team") && Arrays.equals(img.getImageBytes(), PNG), "Group image");
            check(bob.next() instanceof TextMessage text && text.getText().equals("last"), "Last DM");
            check(bob.next() instanceof TextMessage text && text.getText().equals("live"), "Live DM overtook replay");
            // A response on this connection comes after the complete login replay.
            bob.group(MessageType.GROUP_CREATE, "AfterReplay", null);
            check(FileStorage.saveImageMessage("Bob", "Alice", dm), "Could not save direct image");
        }
        try (Peer bob = new Peer("Bob")) {
            bob.login("bob-pass", true);
            bob.group(MessageType.GROUP_CREATE, "NoDuplicates", null);
            List<Message> history = FileStorage.loadConversation("Bob", "Alice");
            check(history.size() == 1 && history.getFirst() instanceof ImageMessage dm
                    && Arrays.equals(dm.getImageBytes(), PNG), "Local direct image history");
        }
    }

    /** A real, isolated TCP connection to one ClientHandler. */
    private static final class Peer implements AutoCloseable {
        private final String user;
        private final Socket socket;
        private final ObjectOutputStream out;
        private final ObjectInputStream in;
        private final Thread handler;

        Peer(String user) throws Exception {
            this.user = user;
            InetAddress local = InetAddress.getLoopbackAddress();
            try (ServerSocket listener = new ServerSocket(0, 1, local)) {
                socket = new Socket(local, listener.getLocalPort());
                socket.setSoTimeout(5000);
                handler = Thread.ofPlatform().daemon().start(new ClientHandler(listener.accept()));
            }
            out = new ObjectOutputStream(socket.getOutputStream());
            out.flush();
            in = new ObjectInputStream(socket.getInputStream());
        }

        void send(Message msg) throws Exception {
            out.writeObject(msg);
            out.flush();
        }

        void login(String password, boolean success) throws Exception {
            send(new SystemMessage(MessageType.LOGIN, user, password, true, null));
            check(in.readObject() instanceof SystemMessage reply && reply.getType() == MessageType.LOGIN
                    && reply.isSuccess() == success, "Unexpected login response for " + user);
            if (success) {
                // LOGIN is sent before addClient. Wait until other users can address this peer.
                check(in.readObject() instanceof SystemMessage contacts
                        && contacts.getType() == MessageType.CONTACT_LIST && contacts.getContacts().contains(user),
                        "Missing online registration for " + user);
            }
        }

        void group(MessageType action, String group, String member) throws Exception {
            send(new GroupMessage(action, user, group, member));
            while (true) {
                Message msg = (Message) in.readObject();
                if (msg.getType() == MessageType.CONTACT_LIST) {
                    continue;
                }
                check(msg instanceof GroupMessage, "Unexpected delivery before group update: " + msg.getType());
                if (msg.getReceiver().equals(group)) {
                    return;
                }
            }
        }

        Message next() throws Exception {
            Message msg;
            do {
                msg = (Message) in.readObject();
            } while (msg.getType() == MessageType.CONTACT_LIST || msg.getType() == MessageType.GROUP_UPDATE);
            return msg;
        }

        @Override
        public void close() throws Exception {
            socket.close();
            handler.join(5000);
            check(!handler.isAlive(), "Client handler did not stop");
        }
    }

    private static void check(boolean passed, String reason) {
        if (!passed) {
            throw new AssertionError(reason);
        }
    }
}
