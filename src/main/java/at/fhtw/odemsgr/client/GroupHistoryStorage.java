package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileReader;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Blocking file operations for group messages. The receiver is the group key. */
public final class GroupHistoryStorage {
    private static final Path DIRECTORY = Path.of("data", "chats", "groups");
    private static final Path MEDIA_DIRECTORY = DIRECTORY.resolve("media");
    private static final String IMAGE_RECORD_PREFIX = "IMG|";

    private GroupHistoryStorage() {
    }

    public static synchronized void saveMessage(String currentUser, String groupId, TextMessage message)
            throws IOException {
        Path file = historyFile(currentUser, groupId);
        if (message == null || !message.isGroup() || !groupId.equals(message.getReceiver())
                || isBlank(message.getSender()) || isBlank(message.getText()) || message.getTimestamp() < 0) {
            throw new IllegalArgumentException("Invalid group message");
        }

        String line = message.getTimestamp() + "|" + escape(message.getSender()) + "|"
                + escape(groupId) + "|" + escape(message.getText()) + "|";

        Files.createDirectories(DIRECTORY);
        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                     StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (Files.size(file) > 0) {
                writer.newLine();
            }
            writer.write(line);
        }
    }

    public static synchronized void saveImageMessage(String currentUser, String groupId, ImageMessage message)
            throws IOException {
        Path file = historyFile(currentUser, groupId);
        if (message == null || !message.isGroup() || !groupId.equals(message.getReceiver())
                || isBlank(message.getSender()) || message.getTimestamp() < 0) {
            throw new IllegalArgumentException("Invalid group image message");
        }

        byte[] bytes = message.getImageBytes();
        String validationError = ImageMessage.validatePayload(message.getFileName(), bytes);
        if (validationError != null) {
            throw new IllegalArgumentException(validationError);
        }

        String mediaFileName = UUID.randomUUID() + extractExtension(message.getFileName());
        Path mediaFile = MEDIA_DIRECTORY.resolve(mediaFileName);
        try {
            Files.createDirectories(MEDIA_DIRECTORY);
            Files.write(mediaFile, bytes);
        } catch (IOException e) {
            deleteQuietly(mediaFile);
            throw e;
        }

        String line = IMAGE_RECORD_PREFIX + message.getTimestamp() + "|"
                + escape(message.getSender()) + "|"
                + escape(groupId) + "|"
                + escape(message.getFileName()) + "|"
                + escape(mediaFileName) + "|";

        Files.createDirectories(DIRECTORY);
        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedWriter writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                     StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            if (Files.size(file) > 0) {
                writer.newLine();
            }
            writer.write(line);
        } catch (IOException e) {
            deleteQuietly(mediaFile);
            throw e;
        }
    }

    public static synchronized List<TextMessage> loadHistory(String currentUser, String groupId)
            throws IOException {
        Path file = historyFile(currentUser, groupId);
        List<TextMessage> history = new ArrayList<>();
        if (Files.notExists(file)) {
            return history;
        }

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedReader reader = new BufferedReader(new FileReader(file.toFile(), StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.startsWith(IMAGE_RECORD_PREFIX)) {
                    continue;
                }
                try {
                    history.add(parseMessage(line, groupId));
                } catch (IllegalArgumentException e) {
                    System.err.println("Skipping invalid group chat record on line " + lineNumber);
                }
            }
        }
        history.sort(Comparator.comparingLong(TextMessage::getTimestamp));
        return history;
    }

    public static synchronized List<Message> loadConversation(String currentUser, String groupId)
            throws IOException {
        Path file = historyFile(currentUser, groupId);
        List<Message> history = new ArrayList<>();
        if (Files.notExists(file)) {
            return history;
        }

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedReader reader = new BufferedReader(new FileReader(file.toFile(), StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                try {
                    history.add(line.startsWith(IMAGE_RECORD_PREFIX)
                            ? parseImageMessage(line, groupId)
                            : parseMessage(line, groupId));
                } catch (IllegalArgumentException | IOException e) {
                    System.err.println("Skipping invalid group chat record on line " + lineNumber + ": " + e.getMessage());
                }
            }
        }
        history.sort(Comparator.comparingLong(Message::getTimestamp));
        return history;
    }

    private static TextMessage parseMessage(String line, String groupId) {
        // FileReader replaces broken UTF-8 with U+FFFD. A literal U+FFFD is escaped on write.
        if (line.indexOf('\uFFFD') >= 0) {
            throw new IllegalArgumentException("Invalid UTF-8");
        }
        String[] fields = line.split("\\|", -1);
        if (fields.length != 5 || !fields[4].isEmpty() || !groupId.equals(unescape(fields[2]))) {
            throw new IllegalArgumentException("Invalid group record");
        }
        long timestamp = Long.parseLong(fields[0]);
        String sender = unescape(fields[1]);
        String text = unescape(fields[3]);
        if (timestamp < 0 || sender.isBlank() || text.isBlank()) {
            throw new IllegalArgumentException("Invalid group message");
        }
        return new TextMessage(sender, groupId, text, true, timestamp);
    }

    private static ImageMessage parseImageMessage(String line, String groupId) throws IOException {
        if (line.indexOf('\uFFFD') >= 0) {
            throw new IllegalArgumentException("Invalid UTF-8");
        }
        String[] fields = line.split("\\|", -1);
        if (fields.length != 7 || !fields[6].isEmpty() || !groupId.equals(unescape(fields[3]))) {
            throw new IllegalArgumentException("Invalid group image record");
        }
        long timestamp = Long.parseLong(fields[1]);
        String sender = unescape(fields[2]);
        String originalName = unescape(fields[4]);
        String mediaName = ImageMessage.sanitizeFileName(unescape(fields[5]));
        if (timestamp < 0 || sender.isBlank() || mediaName.isBlank()) {
            throw new IllegalArgumentException("Invalid group image message");
        }

        Path mediaDir = MEDIA_DIRECTORY.normalize();
        Path mediaPath = mediaDir.resolve(mediaName).normalize();
        if (!mediaPath.startsWith(mediaDir) || !Files.isRegularFile(mediaPath)) {
            throw new IOException("Media file missing or invalid: " + mediaName);
        }
        long size = Files.size(mediaPath);
        if (size <= 0 || size > ImageMessage.MAX_IMAGE_BYTES) {
            throw new IllegalArgumentException("Invalid media file size: " + size);
        }
        byte[] bytes = Files.readAllBytes(mediaPath);
        String error = ImageMessage.validatePayload(originalName, bytes);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        return new ImageMessage(sender, groupId, originalName, bytes, true, timestamp);
    }

    private static String extractExtension(String fileName) {
        String clean = ImageMessage.sanitizeFileName(fileName).toLowerCase(Locale.ROOT);
        int dot = clean.lastIndexOf('.');
        return dot >= 0 ? clean.substring(dot) : "";
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            System.err.println("Could not delete orphaned group media file: " + e.getMessage());
        }
    }

    private static Path historyFile(String currentUser, String groupId) {
        if (isBlank(currentUser) || isBlank(groupId)) {
            throw new IllegalArgumentException("User and group are required");
        }
        String key = escape(currentUser) + "|" + escape(groupId);
        UUID id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        return DIRECTORY.resolve(id + ".txt");
    }

    private static FileChannel openLockChannel(Path file) throws IOException {
        return FileChannel.open(file.resolveSibling(file.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String escape(String value) {
        return value.replace("%", "%25").replace("|", "%7C")
                .replace("\r", "%0D").replace("\n", "%0A").replace("\uFFFD", "%FFFD");
    }

    private static String unescape(String value) {
        return value.replace("%FFFD", "\uFFFD").replace("%0A", "\n").replace("%0D", "\r")
                .replace("%7C", "|").replace("%25", "%");
    }
}
