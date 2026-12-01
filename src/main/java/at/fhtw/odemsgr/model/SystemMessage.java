package at.fhtw.odemsgr.model;

import java.util.List;

public class SystemMessage extends Message {
    private final String info;              // e.g., password or status text
    private final boolean success;
    private final List<String> contacts;    // Online usernames

    public SystemMessage(MessageType type, String sender, String info, boolean success, List<String> contacts) {
        super(type, sender, "SERVER");
        this.info = info;
        this.success = success;
        this.contacts = contacts;
    }

    public String getInfo() { return info; }
    public boolean isSuccess() { return success; }
    public List<String> getContacts() { return contacts; }

    @Override
    public String formatForLog() {
        return "[" + type + "] " + sender + " (" + info + ")";
    }
}
