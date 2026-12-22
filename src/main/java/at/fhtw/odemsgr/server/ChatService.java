package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.TextMessage;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;

public class ChatService {
    // Reject group texts until ServerMain registers the membership lookup.
    private static volatile Function<String, List<String>> groupMembersResolver = group -> List.of();

    public static void setGroupMembersResolver(Function<String, List<String>> resolver) {
        groupMembersResolver = resolver != null ? resolver : group -> List.of();
    }

    public static void handleText(TextMessage msg) {
        if (msg == null
                || isBlank(msg.getSender())
                || isBlank(msg.getReceiver())
                || isBlank(msg.getText())) {
            return;
        }
        if (msg.isGroup()) {
            handleGroupText(msg);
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

    private static void handleGroupText(TextMessage msg) {
        List<String> members = groupMembersResolver.apply(msg.getReceiver());
        if (members == null || !members.contains(msg.getSender())) {
            return;
        }

        System.out.println("[CHAT] " + msg.formatForLog());

        // The sender already displays its own message locally.
        for (String member : new LinkedHashSet<>(members)) {
            if (isBlank(member) || member.equals(msg.getSender())) {
                continue;
            }
            ClientHandler target = ServerMain.getClient(member);
            if (target != null) {
                target.send(msg);
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
