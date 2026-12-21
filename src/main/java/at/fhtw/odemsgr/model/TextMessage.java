package at.fhtw.odemsgr.model;

public class TextMessage extends Message {
    private static final long serialVersionUID = 5437040970416247670L;

    private final String text;
    private final boolean isGroup;

    public TextMessage(String sender, String receiver, String text) {
        this(sender, receiver, text, false);
    }

    public TextMessage(String sender, String receiver, String text, long timestamp) {
        this(sender, receiver, text, false, timestamp);
    }

    public TextMessage(String sender, String receiver, String text, boolean isGroup) {
        this(sender, receiver, text, isGroup, System.currentTimeMillis());
    }

    public TextMessage(String sender, String receiver, String text, boolean isGroup, long timestamp) {
        super(MessageType.TEXT, sender, receiver, timestamp);
        this.text = text;
        this.isGroup = isGroup;
    }

    public String getText() { return text; }

    public boolean isGroup() { return isGroup; }

    @Override
    public String formatForLog() {
        return sender + " -> " + (isGroup ? "[Group:" + receiver + "]" : receiver) + ": " + text;
    }
}
