package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.util.ArrayList;
import java.util.List;

public class GroupChatServiceTest {
    private static class TestClient extends ClientHandler {
        private final List<Message> inbox = new ArrayList<>();

        TestClient(String name) {
            super(null); // Capture deliveries in memory instead of opening a socket.
            setUsername(name);
            ServerMain.addClient(name, this);
        }

        @Override
        public boolean trySend(Message message) {
            inbox.add(message);
            return true;
        }

        void expect(Message... messages) {
            check(inbox.equals(List.of(messages)), "Unexpected deliveries for " + getUsername());
            inbox.clear();
        }
    }

    public static void main(String[] args) throws Exception {
        testSerialization();

        TestClient alice = new TestClient("Alice");
        TestClient bob = new TestClient("Bob");
        TestClient cara = new TestClient("Cara");
        TestClient team = new TestClient("Team");
        try {
            TextMessage first = new TextMessage("Alice", "Team", "hello", true);
            ChatService.handleText(first);
            team.expect();
            bob.expect();
            cara.expect();

            List<String> members = new ArrayList<>(List.of("Alice", "Bob", "Bob", "Offline", "Cara"));
            ChatService.setGroupMembersResolver(group -> group.equals("Team") ? members : List.of());
            ChatService.handleText(first);
            bob.expect(first);
            cara.expect(first);
            alice.expect();
            team.expect();

            members.remove("Cara");
            TextMessage second = new TextMessage("Bob", "Team", "reply", true);
            ChatService.handleText(second);
            alice.expect(second);
            bob.expect();
            cara.expect();

            ChatService.handleText(new TextMessage("Cara", "Team", "removed", true));
            ChatService.handleText(new TextMessage("Team", "Team", "outsider", true));
            ChatService.handleText(new TextMessage("Alice", "Bob", "unknown group", true));
            TextMessage direct = new TextMessage("Alice", "Team", "private");
            ChatService.handleText(direct);
            team.expect(direct);
            alice.expect();
            bob.expect();
            cara.expect();

            // A group may also have the same name as its sender.
            members.add("Team");
            TextMessage sameName = new TextMessage("Team", "Team", "group", true);
            ChatService.handleText(sameName);
            alice.expect(sameName);
            bob.expect(sameName);
            team.expect();
            cara.expect();

            ChatService.setGroupMembersResolver(null);
            ChatService.handleText(first);
            team.expect();
            bob.expect();
            cara.expect();
        } finally {
            ChatService.setGroupMembersResolver(null);
            for (TestClient client : List.of(alice, bob, cara, team)) {
                ServerMain.removeClient(client.getUsername());
            }
        }
        System.out.println("ALL GROUP TEXT TESTS PASSED");
    }

    private static void testSerialization() throws Exception {
        check(ObjectStreamClass.lookup(TextMessage.class).getSerialVersionUID() == 5437040970416247670L,
                "TextMessage serialVersionUID changed");
        check(!new TextMessage("Alice", "Team", "direct").isGroup(), "Direct message expected");
        for (TextMessage original : List.of(new TextMessage("Alice", "Team", "direct", 10L),
                new TextMessage("Alice", "Team", "group", true, 20L))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(original);
            }
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                TextMessage copy = (TextMessage) in.readObject();
                check(copy.isGroup() == original.isGroup() && copy.getTimestamp() == original.getTimestamp()
                        && copy.getSender().equals(original.getSender()) && copy.getReceiver().equals(original.getReceiver())
                        && copy.getText().equals(original.getText()), "Serialization changed the message");
            }
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }
    }
}
