package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

public class GroupHistoryStorageTest {
    private static final String TEXT = "Grüße 👋 | 100% %7C %0A \uFFFD %FFFD\r\nzweite Zeile\nEnde";
    private static final byte[] VALID_PNG = new byte[] {
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4,
        (byte) 0x89, 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
        0x54, 0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, (byte) 0xAE,
        0x42, 0x60, (byte) 0x82
    };

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            runIsolated();
            return;
        }
        check(Files.isSameFile(Path.of("."), Path.of(args[0])), "Unexpected test directory");
        switch (args[1]) {
            case "write" -> writeHistory();
            case "reload" -> verifyHistory();
            case "parallel" -> writeConcurrently(args[2]);
            case "verify" -> verifyConcurrentHistory();
            default -> throw new IllegalArgumentException("Unknown test");
        }
    }

    private static void runIsolated() throws Exception {
        Path dir = Files.createTempDirectory("ode-group-history-");
        try {
            check(start(dir, "write", "").waitFor() == 0, "Write failed");
            check(start(dir, "reload", "").waitFor() == 0, "Reload failed");

            Process first = start(dir, "parallel", "Alice");
            Process second = start(dir, "parallel", "Bob");
            int firstExit = first.waitFor();
            int secondExit = second.waitFor();
            check(firstExit == 0 && secondExit == 0, "Parallel writes failed");
            check(start(dir, "verify", "").waitFor() == 0, "Parallel history check failed");
        } finally {
            try (var files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
        }
        System.out.println("ALL GROUP HISTORY TESTS PASSED");
    }

    private static Process start(Path dir, String test, String sender) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator));
        return new ProcessBuilder(java, "-cp", classPath, GroupHistoryStorageTest.class.getName(),
                dir.toString(), test, sender).directory(dir.toFile()).inheritIO().start();
    }

    private static void writeHistory() throws IOException {
        check(GroupHistoryStorage.loadHistory("Alice", "Team").isEmpty(), "Missing history");
        GroupHistoryStorage.saveMessage("Alice", "Team", new TextMessage("Bob", "Team", TEXT, true, 200));

        try (var files = Files.list(Path.of("data", "chats", "groups"))) {
            Path history = files.filter(path -> path.toString().endsWith(".txt")).findFirst().orElseThrow();
            // The original group file format had no explicit group flag.
            Files.writeString(history, "\n300|Cara|Team|old record|", StandardOpenOption.APPEND);
            Files.writeString(history, "\nbad\nx|Bob|Team|text|\n-1|Bob|Team|text|"
                    + "\n15|Bob|Other|foreign|\n20||Team|empty sender|\n30|Bob|Team|truncated",
                    StandardOpenOption.APPEND);
            Files.writeString(history, "\n45|Bob|Team|broken", StandardOpenOption.APPEND);
            Files.write(history, new byte[]{(byte) 0xff, '|'}, StandardOpenOption.APPEND);
        }
        GroupHistoryStorage.saveMessage("Alice", "Team", new TextMessage("Alice", "Team", "first", true, 100));
        GroupHistoryStorage.saveImageMessage("Alice", "Team", new ImageMessage("Cara", "Team", "diagram.png", VALID_PNG, true, 150));
        GroupHistoryStorage.saveMessage("Bob", "Team", new TextMessage("Alice", "Team", "other user", true, 110));
        GroupHistoryStorage.saveMessage("Alice", "Other", new TextMessage("Cara", "Other", "other group", true, 120));
        FileStorage.saveMessage("Alice", "Team", new TextMessage("Alice", "Team", "private", 130));

        GroupHistoryStorage.saveMessage("A|B", "C", new TextMessage("D|%ö", "C", TEXT, true, 140));
        expectRejected(new TextMessage("Bob", "Other", "wrong", true, 150));
        expectRejected(new TextMessage("Alice", "Team", "direct", 160));
        FileStorage.saveMessage("Alice", "Team", new TextMessage("Alice", "Team", "group", true, 170));
    }

    private static void expectRejected(TextMessage message) throws IOException {
        try {
            GroupHistoryStorage.saveMessage("Alice", "Team", message);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Invalid group message accepted");
    }

    private static void verifyHistory() throws IOException {
        List<TextMessage> team = GroupHistoryStorage.loadHistory("Alice", "Team");
        check(team.size() == 3, "Damaged or foreign records included");
        check(team.stream().allMatch(TextMessage::isGroup), "Lost group flag on reload");
        verifyMessage(team.get(2), "Cara", "Team", "old record", 300);
        verifyMessage(team.get(0), "Alice", "Team", "first", 100);
        verifyMessage(team.get(1), "Bob", "Team", TEXT, 200);
        List<Message> conversation = GroupHistoryStorage.loadConversation("Alice", "Team");
        check(conversation.size() == 4, "Expected 3 texts + 1 image in group conversation, got " + conversation.size());
        verifyMessage((TextMessage) conversation.get(0), "Alice", "Team", "first", 100);
        check(conversation.get(1) instanceof ImageMessage img
                && img.isGroup() && "Cara".equals(img.getSender()) && "Team".equals(img.getReceiver())
                && "diagram.png".equals(img.getFileName()) && img.getTimestamp() == 150
                && Arrays.equals(VALID_PNG, img.getImageBytes()), "Wrong group image on reload");
        verifyMessage((TextMessage) conversation.get(2), "Bob", "Team", TEXT, 200);
        verifyMessage((TextMessage) conversation.get(3), "Cara", "Team", "old record", 300);
        verifyMessage(GroupHistoryStorage.loadHistory("Bob", "Team").getFirst(),
                "Alice", "Team", "other user", 110);
        verifyMessage(GroupHistoryStorage.loadHistory("Alice", "Other").getFirst(),
                "Cara", "Other", "other group", 120);
        verifyMessage(GroupHistoryStorage.loadHistory("A|B", "C").getFirst(), "D|%ö", "C", TEXT, 140);
        check(GroupHistoryStorage.loadHistory("A", "B|C").isEmpty(), "Ambiguous key");
        List<TextMessage> direct = FileStorage.loadHistory("Alice", "Team");
        check(direct.size() == 1 && !direct.getFirst().isGroup(), "Group messages in direct chat");
        verifyMessage(direct.getFirst(), "Alice", "Team", "private", 130);
    }

    private static void verifyMessage(TextMessage msg, String sender, String receiver, String text, long time) {
        check(sender.equals(msg.getSender()) && receiver.equals(msg.getReceiver())
                && text.equals(msg.getText()) && time == msg.getTimestamp(), "Wrong message from " + sender);
    }

    private static void writeConcurrently(String sender) throws Exception {
        try (var pool = Executors.newFixedThreadPool(3)) {
            List<Future<Void>> writes = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                int index = i;
                writes.add(pool.submit(() -> {
                    GroupHistoryStorage.saveMessage("Alice", "Parallel",
                            new TextMessage(sender, "Parallel", sender + index, true, index));
                    if (index % 10 == 0) {
                        verifyOrder(GroupHistoryStorage.loadHistory("Alice", "Parallel"));
                    }
                    return null;
                }));
            }
            for (Future<Void> write : writes) {
                write.get();
            }
        }
    }

    private static void verifyConcurrentHistory() throws IOException {
        List<TextMessage> messages = GroupHistoryStorage.loadHistory("Alice", "Parallel");
        check(messages.size() == 60 && messages.stream().map(TextMessage::getText).distinct().count() == 60,
                "Missing or duplicate messages");
        verifyOrder(messages);
    }

    private static void verifyOrder(List<TextMessage> messages) {
        for (int i = 1; i < messages.size(); i++) {
            check(messages.get(i - 1).getTimestamp() <= messages.get(i).getTimestamp(), "Wrong order");
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }
    }
}
