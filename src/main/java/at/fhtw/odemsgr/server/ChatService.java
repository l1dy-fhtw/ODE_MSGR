package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.TextMessage;

public class ChatService {
    public static void handleText(TextMessage msg) {
        if (msg == null
                || isBlank(msg.getSender())
                || isBlank(msg.getReceiver())
                || isBlank(msg.getText())) {
            return;
        }
        if (msg.getSender().equals(msg.getReceiver())) {
            return;
        }

        System.out.println("[CHAT] " + msg.formatForLog());

        ClientHandler target = ServerMain.getClient(msg.getReceiver());
        if (target != null) {
            target.send(msg);
        } else {
            System.out.println("[CHAT] Receiver offline: " + msg.getReceiver());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
