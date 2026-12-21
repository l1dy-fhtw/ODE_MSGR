package at.fhtw.odemsgr.client;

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
import java.util.UUID;

public class FileStorage {
    private static final File CHAT_DIRECTORY = new File("data/chats");

    public static synchronized void saveMessage(String myUser, String partnerUser, TextMessage msg) {
        if (!validUsers(myUser, partnerUser) || msg == null || msg.isGroup() || msg.getText() == null
                || msg.getTimestamp() < 0 || !belongsToChat(myUser, partnerUser, msg)) {
            System.err.println("Cannot save message: invalid chat or message.");
            return;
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
        } catch (IOException e) {
            System.err.println("Could not save chat message: " + e.getMessage());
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

    private static boolean validUsers(String myUser, String partnerUser) {
        return myUser != null && !myUser.isBlank() && partnerUser != null && !partnerUser.isBlank();
    }

    private static boolean belongsToChat(String myUser, String partnerUser, TextMessage msg) {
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

    private static String escape(String value) {
        return value.replace("%", "%25").replace("|", "%7C")
                .replace("\r", "%0D").replace("\n", "%0A");
    }

    private static String unescape(String value) {
        return value.replace("%0A", "\n").replace("%0D", "\r")
                .replace("%7C", "|").replace("%25", "%");
    }
}
