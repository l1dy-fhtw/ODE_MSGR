package at.fhtw.odemsgr.model;

import java.io.Serializable;

public abstract class Message implements Serializable {
    protected final MessageType type;
    protected final String sender;
    protected final String receiver;
    protected final long timestamp = System.currentTimeMillis();

    protected Message(MessageType type, String sender, String receiver) {
        this.type = type;
        this.sender = sender;
        this.receiver = receiver;
    }

    public MessageType getType() { return type; }
    public String getSender() { return sender; }
    public String getReceiver() { return receiver; }
    public long getTimestamp() { return timestamp; }

    public abstract String formatForLog();
}
