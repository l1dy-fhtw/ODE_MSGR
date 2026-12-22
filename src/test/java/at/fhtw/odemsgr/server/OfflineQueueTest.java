package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public class OfflineQueueTest {
    private static final String TEXT = "Grüße | 100%\nzweite Zeile";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            Path dir = Files.createTempDirectory("ode-offline-");
            try {
                run(dir, "offlineSend");
                run(dir, "offlineLogin");
                run(dir, "write");
                run(dir, "restart");
                run(dir, "retry");
                run(dir, "socketFailure");
                run(dir, "socketRetry");
                run(dir, "damage");
                run(dir, "verify");
            } finally {
                try (var files = Files.walk(dir)) {
                    for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(file);
                    }
                }
            }
            System.out.println("ALL OFFLINE QUEUE TESTS PASSED");
            return;
        }
        check(Files.isSameFile(Path.of("."), Path.of(args[0])), "Unexpected test directory");
        switch (args[1]) {
            case "offlineSend" -> OfflineDeliveryIntegrationTest.sendWhileOffline();
            case "offlineLogin" -> OfflineDeliveryIntegrationTest.loginAfterRestart();
            case "write" -> writeMessages();
            case "restart" -> afterRestart();
            case "retry" -> retryAfterRestart();
            case "socketFailure" -> socketDelivery(false);
            case "socketRetry" -> socketDelivery(true);
            case "damage" -> damagedQueue();
            case "verify" -> {
                check(drain("Bob").isEmpty(), "Delivered messages returned after restart");
                check(drain("Eve").isEmpty(), "Socket retry left messages pending");
                concurrentAccess();
                check(drain("Dave").stream().map(TextMessage::getText).toList().equals(List.of("retry", "last")),
                        "Damaged queue lost or duplicated messages after restart");
                check(drain("Dave").isEmpty(), "Retry left messages behind");
                interruptedAppend();
            }
            default -> throw new IllegalArgumentException("Unknown test phase");
        }
    }

    private static void writeMessages() throws Exception {
        check(drain("Bob").isEmpty(), "Empty queue");
        OfflineQueue.enqueue("Bob", new TextMessage("Alice", "Bob", TEXT, 500));
        TextMessage group = new TextMessage("Alice", "Team", "shared", 100);
        OfflineQueue.enqueue("Bob", group);
        OfflineQueue.enqueue("Cara", group);
        OfflineQueue.enqueue("Bob", new TextMessage("Alice", "Bob", "last", 100));
        check(drain("Team").isEmpty(), "Group name used as recipient");
        try {
            OfflineQueue.enqueue("Server", new SystemMessage(MessageType.LOGIN, "Bob", null, true, null));
            throw new AssertionError("Login message accepted");
        } catch (IllegalArgumentException expected) {
            check(drain("Server").isEmpty(), "Login message persisted");
        }
    }

    private static void afterRestart() throws Exception {
        List<Message> attempts = new ArrayList<>();
        int count = OfflineQueue.drain("Bob", message -> {
            attempts.add(message);
            return attempts.size() == 1;
        });
        check(count == 1 && attempts.size() == 2, "Did not stop at first failure");
        TextMessage first = (TextMessage) attempts.getFirst();
        check(first.getText().equals(TEXT) && first.getTimestamp() == 500
                && first.getSender().equals("Alice") && first.getReceiver().equals("Bob"), "FIFO or data loss");

        List<TextMessage> other = drain("Cara");
        check(other.size() == 1 && other.getFirst().getReceiver().equals("Team"), "Recipient isolation");
        OfflineQueue.enqueue("Bob", new TextMessage("Alice", "Bob", "new", 1));
    }

    private static void retryAfterRestart() throws Exception {
        List<TextMessage> rest = drain("Bob");
        check(rest.stream().map(TextMessage::getText).toList().equals(List.of("shared", "last", "new")),
                "Incorrect retry order");
        check(rest.getFirst().getReceiver().equals("Team"), "Group target changed");
    }

    private static void socketDelivery(boolean retry) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             TestSocket socket = new TestSocket(listener);
             Socket peer = listener.accept()) {
            peer.setSoTimeout(5000);
            ClientHandler handler = new ClientHandler(socket);
            if (!retry) {
                for (String text : List.of("first", "second", "third")) {
                    OfflineQueue.enqueue("Eve", new TextMessage("Alice", "Eve", text));
                }
                check(OfflineQueue.drain("Eve", handler::trySend) == 0, "Uninitialized socket accepted messages");
            }

            Thread worker = Thread.startVirtualThread(handler);
            try (ObjectOutputStream output = new ObjectOutputStream(peer.getOutputStream());
                 ObjectInputStream input = new ObjectInputStream(peer.getInputStream())) {
                if (retry) {
                    check(OfflineQueue.drain("Eve", handler::trySend) == 2, "Wrong retry count");
                    expectText(input, "second");
                    expectText(input, "third");
                    socket.shutdownOutput();
                    check(!handler.trySend(new TextMessage("Alice", "Eve", "late")), "Output shut down");
                } else {
                    handler.send(new TextMessage("Alice", "Eve", "legacy"));
                    expectText(input, "legacy");
                    int count = OfflineQueue.drain("Eve", message -> {
                        socket.failWrites = ((TextMessage) message).getText().equals("second");
                        return handler.trySend(message);
                    });
                    check(count == 1 && socket.isClosed(), "Write failure did not stop delivery");
                    expectText(input, "first");
                    check(!handler.trySend(new TextMessage("Alice", "Eve", "late")), "Broken stream reused");
                }
            }
            worker.join(5000);
            check(!worker.isAlive(), "Client handler did not stop");
        }
    }

    private static void expectText(ObjectInputStream input, String text) throws Exception {
        check(input.readObject() instanceof TextMessage message && text.equals(message.getText()),
                "Expected socket message: " + text);
    }

    // A real TCP disconnect may only be detected on a later write.
    private static class TestSocket extends Socket {
        private volatile boolean failWrites;

        TestSocket(ServerSocket listener) throws IOException {
            super(listener.getInetAddress(), listener.getLocalPort());
        }

        @Override
        public OutputStream getOutputStream() throws IOException {
            return new FilterOutputStream(super.getOutputStream()) {
                @Override
                public void write(int value) throws IOException {
                    if (failWrites) {
                        throw new IOException("Simulated socket write failure");
                    }
                    super.write(value);
                }
            };
        }
    }

    private static void damagedQueue() throws Exception {
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "first"));
        Path file = onlyQueueFile();
        String first = Files.readString(file);
        Files.writeString(file, "broken!\n" + first + "\n" + first.substring(0, 20) + "\n");
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "retry"));
        Files.write(file, new byte[] {(byte) 0xff, '\n'}, StandardOpenOption.APPEND);
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "last"));

        List<String> attempts = new ArrayList<>();
        int count = OfflineQueue.drain("Dave", message -> {
            attempts.add(((TextMessage) message).getText());
            return attempts.size() == 1;
        });
        check(count == 1 && attempts.equals(List.of("first", "retry")), "Skipped records changed delivery order");
    }

    private static void interruptedAppend() throws Exception {
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "complete"));
        Path file = onlyQueueFile();
        String record = Files.readString(file).stripTrailing();
        Files.writeString(file, record);
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "next"));
        Files.writeString(file, record.substring(0, 20), StandardOpenOption.APPEND);
        OfflineQueue.enqueue("Dave", new TextMessage("Alice", "Dave", "after crash"));
        check(drain("Dave").stream().map(TextMessage::getText).toList()
                .equals(List.of("complete", "next", "after crash")), "Unterminated record swallowed a message");
        check(Files.notExists(file), "Processed queue was not removed");
    }

    private static Path onlyQueueFile() throws IOException {
        try (var files = Files.list(Path.of("data", "offline"))) {
            List<Path> queues = files.filter(path -> path.toString().endsWith(".queue")).toList();
            check(queues.size() == 1, "Expected only Dave's queue");
            return queues.getFirst();
        }
    }

    private static void concurrentAccess() throws Exception {
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> writers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String sender = "Sender" + i;
                writers.add(pool.submit(() -> {
                    for (int n = 0; n < 25; n++) {
                        OfflineQueue.enqueue("Bob", new TextMessage(sender, "Bob", sender + "-" + n));
                    }
                    return null;
                }));
            }
            for (Future<?> writer : writers) {
                writer.get();
            }
            var first = pool.submit(() -> drain("Bob"));
            var second = pool.submit(() -> drain("Bob"));
            List<TextMessage> all = first.get();
            all.addAll(second.get());
            check(all.size() == 100 && all.stream().map(TextMessage::getText).distinct().count() == 100,
                    "Concurrent loss or duplicate");
            for (int i = 0; i < 4; i++) {
                String sender = "Sender" + i;
                int next = 0;
                for (TextMessage message : all) {
                    if (message.getSender().equals(sender)) {
                        check(message.getText().equals(sender + "-" + next++), "Sender order changed");
                    }
                }
                check(next == 25, "Incomplete sender history");
            }
        }
    }

    private static List<TextMessage> drain(String recipient) throws Exception {
        List<TextMessage> messages = new ArrayList<>();
        OfflineQueue.drain(recipient, message -> messages.add((TextMessage) message));
        return messages;
    }

    private static void run(Path dir, String phase) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator));
        Process process = new ProcessBuilder(java, "-cp", classPath, OfflineQueueTest.class.getName(),
                dir.toString(), phase).directory(dir.toFile()).inheritIO().start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor();
            throw new AssertionError(phase + " timed out");
        }
        check(process.exitValue() == 0, phase + " failed");
    }

    private static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
