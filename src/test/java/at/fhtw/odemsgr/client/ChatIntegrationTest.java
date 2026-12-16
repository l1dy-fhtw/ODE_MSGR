package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;
import at.fhtw.odemsgr.server.ClientHandler;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

public class ChatIntegrationTest {
    private static final long TIMEOUT_MS = 5000;
    private static final Path USERS_FILE = Path.of("data", "users.txt");

    private static class ClientInbox {
        final BlockingQueue<SystemMessage> loginResponses = new LinkedBlockingQueue<>();
        final BlockingQueue<List<String>> contactUpdates = new LinkedBlockingQueue<>();
        final BlockingQueue<TextMessage> texts = new LinkedBlockingQueue<>();

        void onMessage(Message msg) {
            switch (msg.getType()) {
                case LOGIN -> loginResponses.offer((SystemMessage) msg);
                case CONTACT_LIST -> {
                    List<String> contacts = ((SystemMessage) msg).getContacts();
                    if (contacts != null) {
                        contactUpdates.offer(contacts);
                    }
                }
                case TEXT -> texts.offer((TextMessage) msg);
            }
        }
    }

    public static void main(String[] args) {
        ServerConnection alice = new ServerConnection();
        ServerConnection bob = new ServerConnection();
        AtomicBoolean serverRunning = new AtomicBoolean(true);
        List<Socket> acceptedSockets = Collections.synchronizedList(new ArrayList<>());
        ServerSocket serverSocket = null;
        byte[] originalUsersFile = null;
        boolean usersFileExisted = false;
        boolean dataDirExisted = false;
        int exitCode = 1;

        try {
            dataDirExisted = Files.exists(USERS_FILE.getParent());
            usersFileExisted = Files.exists(USERS_FILE);
            if (usersFileExisted) {
                originalUsersFile = Files.readAllBytes(USERS_FILE);
            }

            serverSocket = new ServerSocket(0);
            int port = serverSocket.getLocalPort();
            ServerSocket listeningSocket = serverSocket;

            Thread acceptThread = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        Socket clientSocket = listeningSocket.accept();
                        acceptedSockets.add(clientSocket);
                        Thread handlerThread = new Thread(new ClientHandler(clientSocket), "Test-ClientHandler");
                        handlerThread.setDaemon(true);
                        handlerThread.start();
                    } catch (IOException e) {
                        if (serverRunning.get()) {
                            System.err.println("Accept error: " + e.getMessage());
                        }
                    }
                }
            }, "Test-ServerAccept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            String suffix = String.valueOf(System.currentTimeMillis());
            String aliceName = "test_alice_" + suffix;
            String bobName = "test_bob_" + suffix;
            String password = "secret123";

            ClientInbox aliceInbox = new ClientInbox();
            ClientInbox bobInbox = new ClientInbox();

            alice.connect("localhost", port, aliceInbox::onMessage, null, Runnable::run);
            bob.connect("localhost", port, bobInbox::onMessage, null, Runnable::run);

            alice.send(new SystemMessage(MessageType.LOGIN, aliceName, password, false, null));
            bob.send(new SystemMessage(MessageType.LOGIN, bobName, password, false, null));

            awaitLoginSuccess(aliceInbox, aliceName);
            awaitLoginSuccess(bobInbox, bobName);

            awaitContacts(aliceInbox, List.of(aliceName, bobName), aliceName);
            awaitContacts(bobInbox, List.of(aliceName, bobName), bobName);

            alice.send(new TextMessage(aliceName, bobName, "Hi Bob"));
            TextMessage toBob = awaitText(bobInbox, "Bob");
            assertEquals(aliceName, toBob.getSender(), "Sender to Bob");
            assertEquals(bobName, toBob.getReceiver(), "Receiver to Bob");
            assertEquals("Hi Bob", toBob.getText(), "Text to Bob");

            bob.send(new TextMessage(bobName, aliceName, "Hi Alice"));
            TextMessage toAlice = awaitText(aliceInbox, "Alice");
            assertEquals(bobName, toAlice.getSender(), "Sender to Alice");
            assertEquals(aliceName, toAlice.getReceiver(), "Receiver to Alice");
            assertEquals("Hi Alice", toAlice.getText(), "Text to Alice");

            int burstCount = 20;
            CountDownLatch startGate = new CountDownLatch(1);
            Thread aliceSender = new Thread(() -> {
                awaitLatch(startGate);
                for (int i = 0; i < burstCount; i++) {
                    alice.send(new TextMessage(aliceName, bobName, "A->" + i));
                }
            }, "Test-Alice-Burst");
            Thread bobSender = new Thread(() -> {
                awaitLatch(startGate);
                for (int i = 0; i < burstCount; i++) {
                    bob.send(new TextMessage(bobName, aliceName, "B->" + i));
                }
            }, "Test-Bob-Burst");

            aliceSender.start();
            bobSender.start();
            startGate.countDown();
            aliceSender.join(TIMEOUT_MS);
            bobSender.join(TIMEOUT_MS);

            for (int i = 0; i < burstCount; i++) {
                TextMessage msgBob = awaitText(bobInbox, "Bob burst #" + i);
                assertEquals("A->" + i, msgBob.getText(), "Bob FIFO burst index " + i);

                TextMessage msgAlice = awaitText(aliceInbox, "Alice burst #" + i);
                assertEquals("B->" + i, msgAlice.getText(), "Alice FIFO burst index " + i);
            }

            alice.send(new TextMessage(aliceName, "OfflineUser", "Should not crash server"));
            alice.send(new TextMessage(aliceName, bobName, "After offline check"));
            TextMessage afterOffline = awaitText(bobInbox, "Bob after offline check");
            assertEquals("After offline check", afterOffline.getText(), "Delivery after offline send");

            alice.disconnect();
            bob.disconnect();
            serverRunning.set(false);
            closeQuietly(serverSocket, "ServerSocket");

            if (alice.isConnected() || bob.isConnected()) {
                throw new AssertionError("Expected both connections to report disconnected");
            }

            System.out.println("ALL CHAT INTEGRATION TESTS PASSED");
            exitCode = 0;
        } catch (Throwable t) {
            System.err.println("CHAT INTEGRATION TEST FAILED: " + t.getMessage());
            t.printStackTrace(System.err);
        } finally {
            serverRunning.set(false);
            alice.disconnect();
            bob.disconnect();
            closeQuietly(serverSocket, "ServerSocket");
            synchronized (acceptedSockets) {
                for (Socket socket : acceptedSockets) {
                    closeQuietly(socket, "ClientSocket");
                }
                acceptedSockets.clear();
            }
            restoreUsersFile(usersFileExisted, originalUsersFile, dataDirExisted);
        }
        System.exit(exitCode);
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

    private static TextMessage awaitText(ClientInbox inbox, String label) throws InterruptedException {
        TextMessage msg = inbox.texts.poll(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        if (msg == null) {
            throw new AssertionError("Timed out waiting for text message: " + label);
        }
        return msg;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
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

    private static void restoreUsersFile(boolean usersFileExisted, byte[] originalUsersFile, boolean dataDirExisted) {
        try {
            if (usersFileExisted && originalUsersFile != null) {
                Files.createDirectories(USERS_FILE.getParent());
                Files.write(USERS_FILE, originalUsersFile);
            } else {
                Files.deleteIfExists(USERS_FILE);
                Path dataDir = USERS_FILE.getParent();
                if (!dataDirExisted && Files.isDirectory(dataDir)) {
                    try (Stream<Path> entries = Files.list(dataDir)) {
                        if (entries.findAny().isEmpty()) {
                            Files.deleteIfExists(dataDir);
                        }
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Failed to restore users file: " + e.getMessage());
        }
    }

    private static void assertEquals(String expected, String actual, String context) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(context + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
