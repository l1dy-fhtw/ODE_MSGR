package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;
import at.fhtw.odemsgr.server.DevChatServer;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Pure-Java multithreaded integration test for Real-Time 1:1 Chat (F2).
 */
public class ChatIntegrationTest {
    private static final long TIMEOUT_MS = 5000;

    private static class ClientInbox {
        final BlockingQueue<List<String>> contactUpdates = new LinkedBlockingQueue<>();
        final BlockingQueue<TextMessage> texts = new LinkedBlockingQueue<>();

        void onMessage(Message msg) {
            if (msg.getType() == MessageType.CONTACT_LIST) {
                List<String> contacts = ((SystemMessage) msg).getContacts();
                if (contacts != null) {
                    contactUpdates.offer(contacts);
                }
            } else if (msg.getType() == MessageType.TEXT) {
                texts.offer((TextMessage) msg);
            }
        }
    }

    public static void main(String[] args) {
        DevChatServer server = new DevChatServer();
        ServerConnection alice = new ServerConnection();
        ServerConnection bob = new ServerConnection();
        int exitCode = 1;

        try {
            int port = server.start(0);

            ClientInbox aliceInbox = new ClientInbox();
            ClientInbox bobInbox = new ClientInbox();

            alice.connect("localhost", port, aliceInbox::onMessage, null, Runnable::run);
            bob.connect("localhost", port, bobInbox::onMessage, null, Runnable::run);

            alice.send(new SystemMessage(MessageType.LOGIN, "Alice", "", true, null));
            bob.send(new SystemMessage(MessageType.LOGIN, "Bob", "", true, null));

            awaitContacts(aliceInbox, List.of("Alice", "Bob"), "Alice");
            awaitContacts(bobInbox, List.of("Alice", "Bob"), "Bob");

            // Test 1: Bidirectional 1:1 real-time delivery
            alice.send(new TextMessage("Alice", "Bob", "Hi Bob"));
            TextMessage toBob = awaitText(bobInbox, "Bob");
            assertEquals("Alice", toBob.getSender(), "Test 1 sender to Bob");
            assertEquals("Bob", toBob.getReceiver(), "Test 1 receiver to Bob");
            assertEquals("Hi Bob", toBob.getText(), "Test 1 text to Bob");

            bob.send(new TextMessage("Bob", "Alice", "Hi Alice"));
            TextMessage toAlice = awaitText(aliceInbox, "Alice");
            assertEquals("Bob", toAlice.getSender(), "Test 1 sender to Alice");
            assertEquals("Alice", toAlice.getReceiver(), "Test 1 receiver to Alice");
            assertEquals("Hi Alice", toAlice.getText(), "Test 1 text to Alice");

            // Test 2: Concurrent multithreaded burst + FIFO ordering
            int burstCount = 20;
            CountDownLatch startGate = new CountDownLatch(1);
            Thread aliceSender = new Thread(() -> {
                awaitLatch(startGate);
                for (int i = 0; i < burstCount; i++) {
                    alice.send(new TextMessage("Alice", "Bob", "A->" + i));
                }
            }, "Test-Alice-Burst");
            Thread bobSender = new Thread(() -> {
                awaitLatch(startGate);
                for (int i = 0; i < burstCount; i++) {
                    bob.send(new TextMessage("Bob", "Alice", "B->" + i));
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

            // Test 3: Offline recipient safety
            alice.send(new TextMessage("Alice", "OfflineUser", "Should not crash server"));
            alice.send(new TextMessage("Alice", "Bob", "After offline check"));
            TextMessage afterOffline = awaitText(bobInbox, "Bob after offline check");
            assertEquals("After offline check", afterOffline.getText(), "Test 3 delivery after offline send");

            // Test 4: Clean disconnect
            alice.disconnect();
            bob.disconnect();
            server.stop();

            if (alice.isConnected() || bob.isConnected()) {
                throw new AssertionError("Expected both connections to report disconnected");
            }

            System.out.println("ALL CHAT INTEGRATION TESTS PASSED");
            exitCode = 0;
        } catch (Throwable t) {
            System.err.println("CHAT INTEGRATION TEST FAILED: " + t.getMessage());
            t.printStackTrace(System.err);
        } finally {
            alice.disconnect();
            bob.disconnect();
            server.stop();
        }
        System.exit(exitCode);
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

    private static void assertEquals(String expected, String actual, String context) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(context + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
