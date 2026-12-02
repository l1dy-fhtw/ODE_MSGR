package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.TextMessage;
import java.util.ArrayList;
import java.util.List;

public class FileStorage {
    public static void saveMessage(String myUser, String partnerUser, TextMessage msg) {
        // TODO [PP1 - F3]: Write message to a local file (e.g., data/<myUser>_<partnerUser>.txt or .dat)
    }

    public static List<TextMessage> loadHistory(String myUser, String partnerUser) {
        // TODO [PP1 - F3]: Read saved messages from local file on startup/chat open
        return new ArrayList<>();
    }
}
