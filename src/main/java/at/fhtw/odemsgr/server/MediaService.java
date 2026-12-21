package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.ImageMessage;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

public class MediaService {
    private static volatile Function<String, List<String>> groupMembersResolver = GroupService::getMembers;

    public static void setGroupMembersResolver(Function<String, List<String>> resolver) {
        groupMembersResolver = resolver != null ? resolver : GroupService::getMembers;
    }

    public static void handleImage(ImageMessage msg) {
        if (msg == null || isBlank(msg.getSender()) || isBlank(msg.getReceiver())) {
            return;
        }

        String validationError = ImageMessage.validatePayload(msg.getFileName(), msg.getImageBytes());
        if (validationError != null) {
            System.err.println("[MEDIA] Rejected image from " + msg.getSender() + ": " + validationError);
            return;
        }

        System.out.println("[MEDIA] " + msg.formatForLog());

        if (!msg.isGroup()) {
            if (msg.getSender().equals(msg.getReceiver())) {
                return;
            }
            ClientHandler target = ServerMain.getClient(msg.getReceiver());
            if (target != null) {
                target.send(msg);
            } else {
                System.out.println("[MEDIA] Receiver offline: " + msg.getReceiver());
            }
            return;
        }

        List<String> members = groupMembersResolver.apply(msg.getReceiver());
        if (members == null || !members.contains(msg.getSender())) {
            System.err.println("[MEDIA] Rejected group image: " + msg.getSender()
                    + " is not a member of " + msg.getReceiver());
            return;
        }

        Set<String> uniqueMembers = new LinkedHashSet<>(members);
        for (String member : uniqueMembers) {
            if (member != null && !member.equals(msg.getSender())) {
                ClientHandler target = ServerMain.getClient(member);
                if (target != null) {
                    target.send(msg);
                }
            }
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
