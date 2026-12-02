package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.TextMessage;

public class ChatService {
    public static void handleText(TextMessage msg) {
        // TODO [PP1 - F2]:
        // 1. Find receiver: ClientHandler target = ServerMain.getClient(msg.getReceiver());
        // 2. If online, forward message: if (target != null) target.send(msg);
    }
}
