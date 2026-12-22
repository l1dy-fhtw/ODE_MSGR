package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;

import java.io.IOException;

final class MessageDelivery {
    private MessageDelivery() {
    }

    static void sendOrQueue(String recipient, Message message) {
        synchronized (OfflineQueue.lockFor(recipient)) {
            ClientHandler target = ServerMain.getClient(recipient);
            if (target != null && target.trySend(message)) {
                return;
            }
            try {
                // A future account must not inherit messages addressed to an unknown user.
                if (target != null || AuthService.isRegistered(recipient)) {
                    OfflineQueue.enqueue(recipient, message);
                }
            } catch (IOException e) {
                System.err.println("Could not queue message for " + recipient + ": " + e.getMessage());
            }
        }
    }

    static void replay(ClientHandler client) {
        String recipient = client.getUsername();
        try {
            OfflineQueue.drain(recipient, message -> {
                boolean group = message instanceof TextMessage text && text.isGroup()
                        || message instanceof ImageMessage image && image.isGroup();
                if (group && !GroupService.getMembers(message.getReceiver()).contains(recipient)) {
                    // Discard revoked group entries without blocking the next private message.
                    return true;
                }
                return client.trySend(message);
            });
        } catch (IOException e) {
            System.err.println("Could not load messages for " + recipient + ": " + e.getMessage());
        }
    }
}
