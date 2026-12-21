package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;
import at.fhtw.odemsgr.server.ClientHandler;
import at.fhtw.odemsgr.server.MediaService;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

public class ImageIntegrationTest {
    private static final long TIMEOUT_MS = 5000;
    private static final long NEGATIVE_TIMEOUT_MS = 250;
    private static final Path USERS_FILE = Path.of("data", "users.txt");
    private static final Path CHATS_DIR = Path.of("data", "chats");
    private static final Path MEDIA_DIR = CHATS_DIR.resolve("media");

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

    private static final byte[] VALID_JPEG = new byte[] {
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01,
        0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        (byte) 0xFF, (byte) 0xC0, 0x00, 0x0B, 0x08,
        0x00, 0x01, 0x00, 0x01, 0x01, 0x01, 0x11, 0x00,
        (byte) 0xFF, (byte) 0xD9
    };

    private static class ClientInbox {
        final BlockingQueue<SystemMessage> loginResponses = new LinkedBlockingQueue<>();
        final BlockingQueue<List<String>> contactUpdates = new LinkedBlockingQueue<>();
        final BlockingQueue<TextMessage> texts = new LinkedBlockingQueue<>();
        final BlockingQueue<ImageMessage> images = new LinkedBlockingQueue<>();
        final BlockingQueue<Message> timeline = new LinkedBlockingQueue<>();

        void onMessage(Message msg) {
            switch (msg.getType()) {
                case LOGIN -> loginResponses.offer((SystemMessage) msg);
                case CONTACT_LIST -> {
                    List<String> contacts = ((SystemMessage) msg).getContacts();
                    if (contacts != null) {
                        contactUpdates.offer(contacts);
                    }
                }
                case TEXT -> {
                    texts.offer((TextMessage) msg);
                    timeline.offer(msg);
                }
                case IMAGE -> {
                    images.offer((ImageMessage) msg);
                    timeline.offer(msg);
                }
            }
        }
    }

    public static void main(String[] args) {
        ServerConnection alice = new ServerConnection();
        ServerConnection bob = new ServerConnection();
        ServerConnection charlie = new ServerConnection();
        ServerConnection dave = new ServerConnection();
        AtomicBoolean serverRunning = new AtomicBoolean(true);
        List<Socket> acceptedSockets = Collections.synchronizedList(new ArrayList<>());
        ServerSocket serverSocket = null;
        byte[] originalUsersFile = null;
        boolean usersFileExisted = false;
        boolean dataDirExisted = false;
        boolean chatsDirExisted = false;
        boolean mediaDirExisted = false;
        Set<Path> existingMediaFiles = new HashSet<>();
        List<Path> tempFiles = new ArrayList<>();
        Path testChatFile = null;
        int exitCode = 1;

        try {
            dataDirExisted = Files.exists(USERS_FILE.getParent());
            usersFileExisted = Files.exists(USERS_FILE);
            if (usersFileExisted) {
                originalUsersFile = Files.readAllBytes(USERS_FILE);
            }
            chatsDirExisted = Files.exists(CHATS_DIR);
            mediaDirExisted = Files.exists(MEDIA_DIR);
            if (mediaDirExisted) {
                try (Stream<Path> stream = Files.list(MEDIA_DIR)) {
                    stream.forEach(existingMediaFiles::add);
                }
            }

            serverSocket = new ServerSocket(0);
            int port = serverSocket.getLocalPort();
            ServerSocket listeningSocket = serverSocket;

            Thread acceptThread = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        Socket clientSocket = listeningSocket.accept();
                        acceptedSockets.add(clientSocket);
                        Thread handlerThread = new Thread(new ClientHandler(clientSocket), "Test-ImageClientHandler");
                        handlerThread.setDaemon(true);
                        handlerThread.start();
                    } catch (IOException e) {
                        if (serverRunning.get()) {
                            System.err.println("Accept error: " + e.getMessage());
                        }
                    }
                }
            }, "Test-ImageServerAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            String suffix = String.valueOf(System.currentTimeMillis());
            String aliceName = "img_alice_" + suffix;
            String bobName = "img_bob_" + suffix;
            String charlieName = "img_charlie_" + suffix;
            String daveName = "img_dave_" + suffix;
            String password = "secret123";
            testChatFile = chatHistoryFile(aliceName, bobName);

            ClientInbox aliceInbox = new ClientInbox();
            ClientInbox bobInbox = new ClientInbox();
            ClientInbox charlieInbox = new ClientInbox();
            ClientInbox daveInbox = new ClientInbox();

            alice.connect("localhost", port, aliceInbox::onMessage, null, Runnable::run);
            bob.connect("localhost", port, bobInbox::onMessage, null, Runnable::run);
            alice.send(new SystemMessage(MessageType.LOGIN, aliceName, password, false, null));
            bob.send(new SystemMessage(MessageType.LOGIN, bobName, password, false, null));
            awaitLoginSuccess(aliceInbox, aliceName);
            awaitLoginSuccess(bobInbox, bobName);
            awaitContacts(aliceInbox, List.of(aliceName, bobName), aliceName);
            awaitContacts(bobInbox, List.of(aliceName, bobName), bobName);

            // Test 1: 1:1 PNG & JPEG delivery + byte-for-byte integrity + disk round-trip
            Path tempPng = Files.createTempFile("odemsgr-test-", ".png");
            tempFiles.add(tempPng);
            Files.write(tempPng, VALID_PNG);
            byte[] readPng = ImageIOHelper.readAndValidateImage(tempPng);
            assertBytesEqual(VALID_PNG, readPng, "ImageIOHelper read PNG");

            alice.send(new ImageMessage(aliceName, bobName, "photo.png", readPng, false));
            ImageMessage bobReceivedPng = awaitImage(bobInbox, "Bob receives PNG");
            assertEquals(aliceName, bobReceivedPng.getSender(), "PNG sender");
            assertEquals(bobName, bobReceivedPng.getReceiver(), "PNG receiver");
            assertEquals("photo.png", bobReceivedPng.getFileName(), "PNG filename");
            assertFalse(bobReceivedPng.isGroup(), "PNG isGroup should be false");
            assertBytesEqual(VALID_PNG, bobReceivedPng.getImageBytes(), "PNG payload to Bob");

            Path tempDownload = Files.createTempFile("odemsgr-download-", ".png");
            tempFiles.add(tempDownload);
            ImageIOHelper.saveImage(tempDownload, bobReceivedPng.getImageBytes());
            assertBytesEqual(VALID_PNG, Files.readAllBytes(tempDownload), "Saved PNG matches byte-for-byte");

            bob.send(new ImageMessage(bobName, aliceName, "reply.jpg", VALID_JPEG, false));
            ImageMessage aliceReceivedJpg = awaitImage(aliceInbox, "Alice receives JPEG");
            assertEquals(bobName, aliceReceivedJpg.getSender(), "JPEG sender");
            assertEquals(aliceName, aliceReceivedJpg.getReceiver(), "JPEG receiver");
            assertEquals("reply.jpg", aliceReceivedJpg.getFileName(), "JPEG filename");
            assertFalse(aliceReceivedJpg.isGroup(), "JPEG isGroup should be false");
            assertBytesEqual(VALID_JPEG, aliceReceivedJpg.getImageBytes(), "JPEG payload to Alice");

            // Test 2: Group image fan-out + non-member rejection
            charlie.connect("localhost", port, charlieInbox::onMessage, null, Runnable::run);
            dave.connect("localhost", port, daveInbox::onMessage, null, Runnable::run);
            charlie.send(new SystemMessage(MessageType.LOGIN, charlieName, password, false, null));
            dave.send(new SystemMessage(MessageType.LOGIN, daveName, password, false, null));
            awaitLoginSuccess(charlieInbox, charlieName);
            awaitLoginSuccess(daveInbox, daveName);
            awaitContacts(aliceInbox, List.of(aliceName, bobName, charlieName, daveName), aliceName);

            MediaService.setGroupMembersResolver(group ->
                    "TeamGroup".equals(group) ? List.of(aliceName, bobName, charlieName) : List.of());

            alice.send(new ImageMessage(aliceName, "TeamGroup", "team.png", VALID_PNG, true));
            ImageMessage bobGroupImg = awaitImage(bobInbox, "Bob receives group PNG");
            ImageMessage charlieGroupImg = awaitImage(charlieInbox, "Charlie receives group PNG");
            assertEquals("TeamGroup", bobGroupImg.getReceiver(), "Bob group receiver");
            assertTrue(bobGroupImg.isGroup(), "Bob group flag");
            assertBytesEqual(VALID_PNG, bobGroupImg.getImageBytes(), "Bob group bytes");
            assertEquals("TeamGroup", charlieGroupImg.getReceiver(), "Charlie group receiver");
            assertTrue(charlieGroupImg.isGroup(), "Charlie group flag");
            assertBytesEqual(VALID_PNG, charlieGroupImg.getImageBytes(), "Charlie group bytes");
            assertNoImage(aliceInbox, "Alice should not receive group echo");
            assertNoImage(daveInbox, "Dave (non-member) should not receive group image");

            dave.send(new ImageMessage(daveName, "TeamGroup", "intruder.png", VALID_PNG, true));
            assertNoImage(bobInbox, "Bob should not receive non-member group image");
            assertNoImage(charlieInbox, "Charlie should not receive non-member group image");

            // Test 3: Validation, security & offline resilience
            Path badTxt = Files.createTempFile("odemsgr-bad-", ".txt");
            tempFiles.add(badTxt);
            Files.writeString(badTxt, "not an image", StandardCharsets.UTF_8);
            assertThrowsIllegalArg(() -> ImageIOHelper.readAndValidateImage(badTxt), "Reject .txt extension");

            Path fakePng = Files.createTempFile("odemsgr-fake-", ".png");
            tempFiles.add(fakePng);
            Files.writeString(fakePng, "not really png bytes", StandardCharsets.UTF_8);
            assertThrowsIllegalArg(() -> ImageIOHelper.readAndValidateImage(fakePng), "Reject fake .png magic bytes");

            byte[] bombPng = Arrays.copyOf(VALID_PNG, VALID_PNG.length);
            bombPng[16] = 0x00; bombPng[17] = 0x00; bombPng[18] = 0x4E; bombPng[19] = 0x20;
            bombPng[20] = 0x00; bombPng[21] = 0x00; bombPng[22] = 0x4E; bombPng[23] = 0x20;
            Path bombFile = Files.createTempFile("odemsgr-bomb-", ".png");
            tempFiles.add(bombFile);
            Files.write(bombFile, bombPng);
            assertThrowsIllegalArg(() -> ImageIOHelper.readAndValidateImage(bombFile), "Reject 20000x20000 PNG bomb");

            byte[] oversized = Arrays.copyOf(VALID_PNG, ImageMessage.MAX_IMAGE_BYTES + 1);
            alice.send(new ImageMessage(aliceName, bobName, "notes.txt", VALID_PNG, false));
            alice.send(new ImageMessage(aliceName, bobName, "fake.png", "bad bytes".getBytes(StandardCharsets.UTF_8), false));
            alice.send(new ImageMessage(aliceName, bobName, "huge.png", oversized, false));
            alice.send(new ImageMessage(aliceName, bobName, "bomb.png", bombPng, false));
            alice.send(new ImageMessage(bobName, charlieName, "spoof.png", VALID_PNG, false));
            alice.send(new ImageMessage(aliceName, "OfflineUser", "offline.png", VALID_PNG, false));

            assertNoImage(bobInbox, "Bob should not receive invalid images");
            assertNoImage(charlieInbox, "Charlie should not receive spoofed image");

            alice.send(new ImageMessage(aliceName, bobName, "healthy.png", VALID_PNG, false));
            ImageMessage afterInvalid = awaitImage(bobInbox, "Bob receives valid PNG after invalid packets");
            assertEquals("healthy.png", afterInvalid.getFileName(), "Recovery PNG filename");
            assertBytesEqual(VALID_PNG, afterInvalid.getImageBytes(), "Recovery PNG bytes");

            // Test 4: Local mixed text + image persistence
            FileStorage.saveMessage(aliceName, bobName, new TextMessage(aliceName, bobName, "First text", 1000L));
            FileStorage.saveImageMessage(aliceName, bobName, new ImageMessage(aliceName, bobName, "persisted.png", VALID_PNG, false, 2000L));
            FileStorage.saveMessage(aliceName, bobName, new TextMessage(bobName, aliceName, "Second text", 3000L));

            List<Message> loaded = FileStorage.loadConversation(aliceName, bobName);
            assertEquals("3", String.valueOf(loaded.size()), "Loaded conversation size");
            assertTrue(loaded.get(0) instanceof TextMessage, "First loaded message should be TextMessage");
            assertTrue(loaded.get(1) instanceof ImageMessage, "Second loaded message should be ImageMessage");
            assertTrue(loaded.get(2) instanceof TextMessage, "Third loaded message should be TextMessage");
            assertEquals("First text", ((TextMessage) loaded.get(0)).getText(), "First text content");
            ImageMessage reloadedImg = (ImageMessage) loaded.get(1);
            assertEquals("persisted.png", reloadedImg.getFileName(), "Reloaded image filename");
            assertFalse(reloadedImg.isGroup(), "Reloaded image isGroup");
            assertBytesEqual(VALID_PNG, reloadedImg.getImageBytes(), "Reloaded image bytes");
            assertEquals("Second text", ((TextMessage) loaded.get(2)).getText(), "Third text content");

            List<TextMessage> legacyHistory = FileStorage.loadHistory(aliceName, bobName);
            assertEquals("2", String.valueOf(legacyHistory.size()), "Legacy loadHistory size");
            assertEquals("First text", legacyHistory.get(0).getText(), "Legacy first text");
            assertEquals("Second text", legacyHistory.get(1).getText(), "Legacy second text");

            // Test 5: Interleaved text + image FIFO traffic & clean shutdown
            bobInbox.timeline.clear();
            alice.send(new TextMessage(aliceName, bobName, "interleaved-1"));
            alice.send(new ImageMessage(aliceName, bobName, "interleaved.png", VALID_PNG, false));
            alice.send(new TextMessage(aliceName, bobName, "interleaved-2"));
            alice.send(new ImageMessage(aliceName, bobName, "interleaved.jpg", VALID_JPEG, false));

            Message m1 = awaitTimeline(bobInbox, "Interleaved #1");
            Message m2 = awaitTimeline(bobInbox, "Interleaved #2");
            Message m3 = awaitTimeline(bobInbox, "Interleaved #3");
            Message m4 = awaitTimeline(bobInbox, "Interleaved #4");
            assertTrue(m1 instanceof TextMessage && "interleaved-1".equals(((TextMessage) m1).getText()), "FIFO #1");
            assertTrue(m2 instanceof ImageMessage && Arrays.equals(VALID_PNG, ((ImageMessage) m2).getImageBytes()), "FIFO #2");
            assertTrue(m3 instanceof TextMessage && "interleaved-2".equals(((TextMessage) m3).getText()), "FIFO #3");
            assertTrue(m4 instanceof ImageMessage && Arrays.equals(VALID_JPEG, ((ImageMessage) m4).getImageBytes()), "FIFO #4");

            alice.disconnect();
            bob.disconnect();
            charlie.disconnect();
            dave.disconnect();
            serverRunning.set(false);
            closeQuietly(serverSocket, "ServerSocket");

            if (alice.isConnected() || bob.isConnected() || charlie.isConnected() || dave.isConnected()) {
                throw new AssertionError("Expected all connections to report disconnected");
            }

            System.out.println("ALL IMAGE INTEGRATION TESTS PASSED");
            exitCode = 0;
        } catch (Throwable t) {
            System.err.println("IMAGE INTEGRATION TEST FAILED: " + t.getMessage());
            t.printStackTrace(System.err);
        } finally {
            MediaService.setGroupMembersResolver(null);
            serverRunning.set(false);
            alice.disconnect();
            bob.disconnect();
            charlie.disconnect();
            dave.disconnect();
            closeQuietly(serverSocket, "ServerSocket");
            synchronized (acceptedSockets) {
                for (Socket socket : acceptedSockets) {
                    closeQuietly(socket, "ClientSocket");
                }
                acceptedSockets.clear();
            }
            for (Path temp : tempFiles) {
                deleteQuietly(temp);
            }
            cleanupTestStorage(testChatFile, existingMediaFiles, mediaDirExisted, chatsDirExisted);
            restoreUsersFile(usersFileExisted, originalUsersFile, dataDirExisted);
        }
        System.exit(exitCode);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static void assertThrowsIllegalArg(ThrowingRunnable action, String context) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        } catch (Exception other) {
            throw new AssertionError(context + ": expected IllegalArgumentException but got " + other, other);
        }
        throw new AssertionError(context + ": expected IllegalArgumentException but nothing was thrown");
    }

    private static void awaitLoginSuccess(ClientInbox inbox, String label) throws InterruptedException {
        SystemMessage response = inbox.loginResponses.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (response == null) {
            throw new AssertionError("Timed out waiting for LOGIN response for " + label);
        }
        if (!response.isSuccess()) {
            throw new AssertionError("LOGIN failed for " + label + ": " + response.getInfo());
        }
    }

    private static void awaitContacts(ClientInbox inbox, List<String> expected, String label)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            long remaining = Math.max(1, deadline - System.currentTimeMillis());
            List<String> update = inbox.contactUpdates.poll(remaining, TimeUnit.MILLISECONDS);
            if (update != null && update.containsAll(expected)) {
                return;
            }
        }
        throw new AssertionError("Timed out waiting for contacts " + expected + " on " + label);
    }

    private static ImageMessage awaitImage(ClientInbox inbox, String label) throws InterruptedException {
        ImageMessage msg = inbox.images.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (msg == null) {
            throw new AssertionError("Timed out waiting for image message: " + label);
        }
        return msg;
    }

    private static Message awaitTimeline(ClientInbox inbox, String label) throws InterruptedException {
        Message msg = inbox.timeline.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (msg == null) {
            throw new AssertionError("Timed out waiting for timeline message: " + label);
        }
        return msg;
    }

    private static void assertNoImage(ClientInbox inbox, String context) throws InterruptedException {
        ImageMessage unexpected = inbox.images.poll(NEGATIVE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (unexpected != null) {
            throw new AssertionError(context + ": unexpectedly received " + unexpected.formatForLog());
        }
    }

    private static Path chatHistoryFile(String myUser, String partnerUser) {
        String key = escape(myUser) + "|" + escape(partnerUser);
        UUID id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        return CHATS_DIR.resolve(id + ".txt");
    }

    private static String escape(String value) {
        return value.replace("%", "%25").replace("|", "%7C")
                .replace("\r", "%0D").replace("\n", "%0A");
    }

    private static void cleanupTestStorage(Path testChatFile, Set<Path> existingMediaFiles,
                                           boolean mediaDirExisted, boolean chatsDirExisted) {
        if (testChatFile != null) {
            deleteQuietly(testChatFile);
            deleteQuietly(testChatFile.resolveSibling(testChatFile.getFileName() + ".lock"));
        }
        if (Files.isDirectory(MEDIA_DIR)) {
            try (Stream<Path> entries = Files.list(MEDIA_DIR)) {
                List<Path> created = entries.filter(p -> !existingMediaFiles.contains(p)).toList();
                for (Path p : created) {
                    deleteQuietly(p);
                }
            } catch (IOException e) {
                System.err.println("Failed to clean media dir: " + e.getMessage());
            }
            if (!mediaDirExisted) {
                deleteIfEmpty(MEDIA_DIR);
            }
        }
        if (!chatsDirExisted) {
            deleteIfEmpty(CHATS_DIR);
        }
    }

    private static void restoreUsersFile(boolean usersFileExisted, byte[] originalUsersFile, boolean dataDirExisted) {
        try {
            if (usersFileExisted && originalUsersFile != null) {
                Files.createDirectories(USERS_FILE.getParent());
                Files.write(USERS_FILE, originalUsersFile);
            } else {
                Files.deleteIfExists(USERS_FILE);
                Path dataDir = USERS_FILE.getParent();
                if (!dataDirExisted) {
                    deleteIfEmpty(dataDir);
                }
            }
        } catch (IOException e) {
            System.err.println("Failed to restore users file: " + e.getMessage());
        }
    }

    private static void deleteIfEmpty(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> entries = Files.list(dir)) {
            if (entries.findAny().isEmpty()) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException e) {
            System.err.println("Failed to remove empty dir " + dir + ": " + e.getMessage());
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            System.err.println("Failed to delete " + path + ": " + e.getMessage());
        }
    }

    private static void closeQuietly(AutoCloseable closeable, String label) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception e) {
            System.err.println("Failed to close " + label + ": " + e.getMessage());
        }
    }

    private static void assertEquals(String expected, String actual, String context) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(context + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertBytesEqual(byte[] expected, byte[] actual, String context) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(context + ": byte arrays differ (expected "
                    + (expected == null ? -1 : expected.length) + " B, actual "
                    + (actual == null ? -1 : actual.length) + " B)");
        }
    }

    private static void assertTrue(boolean condition, String context) {
        if (!condition) {
            throw new AssertionError(context + ": expected true but was false");
        }
    }

    private static void assertFalse(boolean condition, String context) {
        if (condition) {
            throw new AssertionError(context + ": expected false but was true");
        }
    }
}
