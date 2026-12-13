package at.fhtw.odemsgr.model;

public class TextMessage extends Message {
    private static final long serialVersionUID = 5437040970416247670L;

    private final String text;

    public TextMessage(String sender, String receiver, String text) {
        this(sender, receiver, text, System.currentTimeMillis());
    }

    public TextMessage(String sender, String receiver, String text, long timestamp) {
        super(MessageType.TEXT, sender, receiver, timestamp);
        this.text = text;
    }

    public String getText() { return text; }

    @Override
    public String formatForLog() {
        return sender + " -> " + receiver + ": " + text;
    }
}
