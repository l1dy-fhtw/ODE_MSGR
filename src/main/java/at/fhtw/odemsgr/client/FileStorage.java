package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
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
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

public class FileStorage {
    private static final File CHAT_DIRECTORY = new File("data/chats");
    private static final Path MEDIA_DIRECTORY = CHAT_DIRECTORY.toPath().resolve("media");
    private static final String IMAGE_RECORD_PREFIX = "IMG|";

    public static void saveMessage(String myUser, String partnerUser, TextMessage msg) {
        trySaveMessage(myUser, partnerUser, msg);
    }

    static synchronized boolean trySaveMessage(String myUser, String partnerUser, TextMessage msg) {
        if (!validUsers(myUser, partnerUser) || msg == null || msg.isGroup() || msg.getText() == null
                || msg.getTimestamp() < 0 || !belongsToChat(myUser, partnerUser, msg)) {
            System.err.println("Cannot save message: invalid chat or message.");
            return false;
        }

        File file = historyFile(myUser, partnerUser);
        String line = msg.getTimestamp() + "|" + escape(msg.getSender()) + "|"
                + escape(msg.getReceiver()) + "|" + escape(msg.getText()) + "|";

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedWriter writer = new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8, true))) {
            if (file.length() > 0) {
                writer.newLine();
            }
            writer.write(line);
            return true;
        } catch (IOException e) {
            System.err.println("Could not save chat message: " + e.getMessage());
            return false;
        }
    }

    public static synchronized boolean saveImageMessage(String myUser, String partnerUser, ImageMessage msg) {
        if (!validUsers(myUser, partnerUser) || msg == null || msg.isGroup()
                || msg.getTimestamp() < 0 || !belongsToChat(myUser, partnerUser, msg)) {
            System.err.println("Cannot save image message: invalid chat or message.");
            return false;
        }

        byte[] bytes = msg.getImageBytes();
        String validationError = ImageMessage.validatePayload(msg.getFileName(), bytes);
        if (validationError != null) {
            System.err.println("Cannot save image message: " + validationError);
            return false;
        }

        String mediaFileName = UUID.randomUUID() + extractExtension(msg.getFileName());
        Path mediaFile = MEDIA_DIRECTORY.resolve(mediaFileName);
        try {
            Files.createDirectories(MEDIA_DIRECTORY);
            Files.write(mediaFile, bytes);
        } catch (IOException e) {
            System.err.println("Could not write image file: " + e.getMessage());
            deleteQuietly(mediaFile);
            return false;
        }

        File file = historyFile(myUser, partnerUser);
        String line = IMAGE_RECORD_PREFIX + msg.getTimestamp() + "|"
                + escape(msg.getSender()) + "|"
                + escape(msg.getReceiver()) + "|"
                + escape(msg.getFileName()) + "|"
                + escape(mediaFileName) + "|";

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedWriter writer = new BufferedWriter(new FileWriter(file, StandardCharsets.UTF_8, true))) {
            if (file.length() > 0) {
                writer.newLine();
            }
            writer.write(line);
            return true;
        } catch (IOException e) {
            System.err.println("Could not save image chat record: " + e.getMessage());
            deleteQuietly(mediaFile);
            return false;
        }
    }

    public static synchronized List<TextMessage> loadHistory(String myUser, String partnerUser) {
        List<TextMessage> history = new ArrayList<>();
        if (!validUsers(myUser, partnerUser)) {
            return history;
        }

        File file = historyFile(myUser, partnerUser);
        if (!file.exists()) {
            return history;
        }

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedReader reader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.startsWith(IMAGE_RECORD_PREFIX)) {
                    continue;
                }
                try {
                    TextMessage message = parseMessage(line);
                    if (belongsToChat(myUser, partnerUser, message)) {
                        history.add(message);
                    }
                } catch (IllegalArgumentException e) {
                    System.err.println("Skipping invalid chat record on line " + lineNumber);
                }
            }
        } catch (IOException e) {
            System.err.println("Could not read chat history: " + e.getMessage());
        }

        history.sort(Comparator.comparingLong(TextMessage::getTimestamp));
        return history;
    }

    public static synchronized List<Message> loadConversation(String myUser, String partnerUser) {
        List<Message> history = new ArrayList<>();
        if (!validUsers(myUser, partnerUser)) {
            return history;
        }

        File file = historyFile(myUser, partnerUser);
        if (!file.exists()) {
            return history;
        }

        try (FileChannel channel = openLockChannel(file);
             FileLock lock = channel.lock();
             BufferedReader reader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                try {
                    Message message = line.startsWith(IMAGE_RECORD_PREFIX)
                            ? parseImageMessage(line)
                            : parseMessage(line);
                    if (belongsToChat(myUser, partnerUser, message)) {
                        history.add(message);
                    }
                } catch (IllegalArgumentException | IOException e) {
                    System.err.println("Skipping invalid chat record on line " + lineNumber + ": " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Could not read chat history: " + e.getMessage());
        }

        history.sort(Comparator.comparingLong(Message::getTimestamp));
        return history;
    }

    static Set<String> loadChatPartners(String user) {
        Set<String> partners = new TreeSet<>();
        File[] files = CHAT_DIRECTORY.listFiles((dir, name) -> name.endsWith(".txt"));
        if (files == null || user == null || user.isBlank()) {
            return partners;
        }
        for (File file : files) {
            try {
                String partner = readPartner(file, user);
                if (partner != null) {
                    partners.add(partner);
                }
            } catch (IOException e) {
                System.err.println("Could not read chat partners from " + file.getName() + ": " + e.getMessage());
            }
        }
        return partners;
    }

    private static String readPartner(File file, String user) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(file, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                // Image records have an extra prefix. No media files need to be loaded here.
                String[] fields = line.split("\\|", -1);
                boolean image = line.startsWith(IMAGE_RECORD_PREFIX);
                if (fields.length != (image ? 7 : 5) || !line.endsWith("|")) {
                    continue;
                }
                String sender = unescape(fields[image ? 2 : 1]);
                String receiver = unescape(fields[image ? 3 : 2]);
                if (!validUsers(sender, receiver) || sender.equals(receiver)) {
                    continue;
                }
                // Both participants may have their own copy on the same computer.
                if (file.equals(historyFile(sender, receiver))) {
                    return user.equals(sender) ? receiver : null;
                }
                if (file.equals(historyFile(receiver, sender))) {
                    return user.equals(receiver) ? sender : null;
                }
            }
        }
        return null;
    }

    private static boolean validUsers(String myUser, String partnerUser) {
        return myUser != null && !myUser.isBlank() && partnerUser != null && !partnerUser.isBlank();
    }

    private static boolean belongsToChat(String myUser, String partnerUser, Message msg) {
        return (myUser.equals(msg.getSender()) && partnerUser.equals(msg.getReceiver()))
                || (partnerUser.equals(msg.getSender()) && myUser.equals(msg.getReceiver()));
    }

    private static File historyFile(String myUser, String partnerUser) {
        String key = escape(myUser) + "|" + escape(partnerUser);
        UUID id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        return new File(CHAT_DIRECTORY, id + ".txt");
    }

    private static Path lockFile(File historyFile) {
        return historyFile.toPath().resolveSibling(historyFile.getName() + ".lock");
    }

    private static FileChannel openLockChannel(File historyFile) throws IOException {
        Files.createDirectories(CHAT_DIRECTORY.toPath());
        return FileChannel.open(lockFile(historyFile),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    private static TextMessage parseMessage(String line) {
        String[] fields = line.split("\\|", -1);
        if (fields.length != 5 || !fields[4].isEmpty()) {
            throw new IllegalArgumentException("Incomplete chat record");
        }
        long timestamp = Long.parseLong(fields[0]);
        if (timestamp < 0) {
            throw new IllegalArgumentException("Invalid timestamp");
        }
        return new TextMessage(unescape(fields[1]), unescape(fields[2]), unescape(fields[3]), timestamp);
    }

    private static ImageMessage parseImageMessage(String line) throws IOException {
        String[] fields = line.split("\\|", -1);
        if (fields.length != 7 || !fields[6].isEmpty()) {
            throw new IllegalArgumentException("Incomplete image chat record");
        }
        long timestamp = Long.parseLong(fields[1]);
        if (timestamp < 0) {
            throw new IllegalArgumentException("Invalid timestamp");
        }
        String sender = unescape(fields[2]);
        String receiver = unescape(fields[3]);
        String originalName = unescape(fields[4]);
        String mediaName = ImageMessage.sanitizeFileName(unescape(fields[5]));
        if (mediaName.isBlank()) {
            throw new IllegalArgumentException("Missing media file name");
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
        return new ImageMessage(sender, receiver, originalName, bytes, false, timestamp);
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
            System.err.println("Could not delete orphaned media file: " + e.getMessage());
        }
    }

    private static String escape(String value) {
        return value.replace("%", "%25").replace("|", "%7C")
                .replace("\r", "%0D").replace("\n", "%0A");
    }

    private static String unescape(String value) {
        return value.replace("%0A", "\n").replace("%0D", "\r")
                .replace("%7C", "|").replace("%25", "%");
    }
}
