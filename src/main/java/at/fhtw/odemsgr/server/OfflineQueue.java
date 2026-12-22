package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Blocking FIFO storage shared by the client handlers of one server process. */
public final class OfflineQueue {
    private static final Path DIRECTORY = Path.of("data", "offline");
    private static final ConcurrentHashMap<Path, Object> LOCKS = new ConcurrentHashMap<>();
    private static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
            "maxdepth=8;maxarray=" + ImageMessage.MAX_IMAGE_BYTES + ";java.lang.Enum;at.fhtw.odemsgr.model.MessageType;"
                    + Message.class.getName() + ";" + TextMessage.class.getName() + ";" + ImageMessage.class.getName() + ";!*");

    private OfflineQueue() {
    }

    // Login, live delivery and queue I/O share the same lock for each recipient.
    static Object lockFor(String recipient) {
        return LOCKS.computeIfAbsent(queueFile(recipient), key -> new Object());
    }

    /** For group messages, recipient is the member's username, not the group in getReceiver(). */
    public static void enqueue(String recipient, Message message) throws IOException {
        Path file = queueFile(recipient);
        if (!isChatMessage(message)) {
            throw new IllegalArgumentException("Only chat messages can be queued");
        }
        synchronized (lockFor(recipient)) {
            Files.createDirectories(DIRECTORY);
            String line = encode(message);
            boolean separate = needsLineBreak(file);
            try (BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                if (separate) {
                    writer.newLine();
                }
                writer.write(line);
                writer.newLine();
            }
        }
    }

    // A previous write may have stopped before its final newline.
    private static boolean needsLineBreak(Path file) throws IOException {
        if (Files.notExists(file) || Files.size(file) == 0) {
            return false;
        }
        try (RandomAccessFile input = new RandomAccessFile(file.toFile(), "r")) {
            input.seek(input.length() - 1);
            int last = input.read();
            return last != '\n' && last != '\r';
        }
    }

    // Invalid UTF-8 becomes a replacement character, which fails Base64 decoding on that line only.
    private static BufferedReader openReader(Path file) throws IOException {
        return new BufferedReader(new InputStreamReader(Files.newInputStream(file), StandardCharsets.UTF_8));
    }

    /**
     * Process records in insertion order under the recipient lock.
     * Return true to consume a delivered or revoked record.
     * Returning false or throwing leaves the current message and the rest pending.
     */
    public static int drain(String recipient, Predicate<Message> deliver) throws IOException {
        Objects.requireNonNull(deliver);
        Path file = queueFile(recipient);
        synchronized (lockFor(recipient)) {
            if (Files.notExists(file)) {
                return 0;
            }
            int delivered = 0;
            int processedLines = 0;
            boolean complete = false;
            try (BufferedReader reader = openReader(file)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    Message message;
                    try {
                        message = decode(line);
                    } catch (IOException e) {
                        processedLines++;
                        System.err.println("Skipping damaged offline record in " + file.getFileName()
                                + " at line " + processedLines + " (" + e.getClass().getSimpleName() + ")");
                        continue;
                    }
                    if (!deliver.test(message)) {
                        return delivered;
                    }
                    processedLines++;
                    delivered++;
                }
                complete = true;
                return delivered;
            } finally {
                if (complete) {
                    Files.delete(file);
                } else if (processedLines > 0) {
                    removeProcessedLines(file, processedLines);
                }
            }
        }
    }

    private static void removeProcessedLines(Path file, int count) throws IOException {
        Path temp = Files.createTempFile(DIRECTORY, "pending-", ".tmp");
        try {
            try (BufferedReader reader = openReader(file);
                 BufferedWriter writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                for (int i = 0; i < count; i++) {
                    reader.readLine();
                }
                reader.transferTo(writer);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Path queueFile(String recipient) {
        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("Recipient is required");
        }
        UUID id = UUID.nameUUIDFromBytes(recipient.getBytes(StandardCharsets.UTF_8));
        return DIRECTORY.resolve(id + ".queue");
    }

    private static boolean isChatMessage(Message message) {
        return message != null && (message.getClass() == TextMessage.class
                || message.getClass() == ImageMessage.class);
    }

    // One independent record per line allows appending messages with binary payloads or line breaks.
    private static String encode(Message message) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(message);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private static Message decode(String line) throws IOException {
        try (ObjectInputStream in = new ObjectInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(line)))) {
            in.setObjectInputFilter(FILTER);
            if (in.readObject() instanceof Message message && isChatMessage(message)) {
                return message;
            }
            throw new IOException("Unexpected offline message type");
        } catch (ClassNotFoundException | IllegalArgumentException e) {
            throw new IOException("Unreadable offline message", e);
        }
    }
}
