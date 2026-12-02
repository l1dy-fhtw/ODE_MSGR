package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.*;

public class AuthService {
    public static void handleLogin(SystemMessage msg, ClientHandler client) {
        // TODO [PP1 - F1]:
        // 1. Save username on client: client.setUsername(msg.getSender());
        // 2. Register in ServerMain: ServerMain.addClient(msg.getSender(), client);
        // 3. Broadcast updated contact list:
        //    ServerMain.broadcast(new SystemMessage(MessageType.CONTACT_LIST, "SERVER", "OK", true, ServerMain.getOnlineUsernames()));
    }
}
