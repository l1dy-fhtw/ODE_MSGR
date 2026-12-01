package at.fhtw.odemsgr.model;

public class TextMessage extends Message {
    private final String text;

    public TextMessage(String sender, String receiver, String text) {
        super(MessageType.TEXT, sender, receiver);
        this.text = text;
    }

    public String getText() { return text; }

    @Override
    public String formatForLog() {
        return sender + " -> " + receiver + ": " + text;
    }
}
