package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public class ChatView extends BorderPane {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final Consumer<TextMessage> onSendMessage;
    private final Label headerLabel = new Label("Select a contact to start chatting");
    private final TextArea chatArea = new TextArea();
    private final TextField messageInput = new TextField();
    private final Button sendButton = new Button("Send");

    private final Map<String, List<TextMessage>> conversations = new HashMap<>();
    private final Set<String> loadedPartners = new HashSet<>();
    private final ExecutorService storageExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ChatView-Storage");
        t.setDaemon(true);
        return t;
    });
    private String currentUser;
    private String activePartner;
    private boolean disconnected = false;

    public ChatView(Consumer<TextMessage> onSendMessage) {
        this.onSendMessage = onSendMessage;

        headerLabel.setPadding(new Insets(8));
        headerLabel.setStyle("-fx-font-weight: bold;");

        chatArea.setEditable(false);
        chatArea.setWrapText(true);

        messageInput.setPromptText("Type a message...");
        HBox.setHgrow(messageInput, Priority.ALWAYS);
        messageInput.setOnAction(e -> handleSend());
        sendButton.setOnAction(e -> handleSend());

        HBox inputBar = new HBox(8, messageInput, sendButton);
        inputBar.setPadding(new Insets(8));

        setTop(headerLabel);
        setCenter(chatArea);
        setBottom(inputBar);

        setInputEnabled(false);
    }

    public void setCurrentUser(String username) {
        this.currentUser = username;
        this.activePartner = null;
        this.disconnected = false;
        conversations.clear();
        loadedPartners.clear();
        chatArea.clear();
        headerLabel.setText("Logged in as " + username + " — select a contact");
        setInputEnabled(false);
    }

    public void setStatusText(String status) {
        headerLabel.setText(status);
    }

    public void openConversation(String partner) {
        if (partner == null || partner.isBlank() || currentUser == null || partner.equals(currentUser)) {
            return;
        }
        if (partner.equals(activePartner)) {
            if (!disconnected) {
                setInputEnabled(true);
            }
            return;
        }
        activePartner = partner;
        if (!disconnected) {
            headerLabel.setText("Chat with " + partner);
            setInputEnabled(true);
        }

        List<TextMessage> currentMessages = conversations.computeIfAbsent(partner, p -> new ArrayList<>());
        renderConversation(currentMessages);

        if (loadedPartners.add(partner) && !storageExecutor.isShutdown()) {
            String userSnapshot = currentUser;
            int liveCountAtLoad = currentMessages.size();
            try {
                storageExecutor.execute(() -> {
                    List<TextMessage> diskHistory = FileStorage.loadHistory(userSnapshot, partner);
                    Platform.runLater(() -> {
                        if (!userSnapshot.equals(currentUser)) {
                            return;
                        }
                        if (diskHistory != null && !diskHistory.isEmpty()) {
                            List<TextMessage> existing = conversations.computeIfAbsent(partner, p -> new ArrayList<>());
                            int safeOffset = Math.min(liveCountAtLoad, existing.size());
                            List<TextMessage> merged = new ArrayList<>(diskHistory);
                            merged.addAll(existing.subList(safeOffset, existing.size()));
                            conversations.put(partner, merged);
                            if (partner.equals(activePartner)) {
                                renderConversation(merged);
                            }
                        }
                    });
                });
            } catch (RejectedExecutionException e) {
                System.err.println("Could not schedule history load: " + e.getMessage());
            }
        }
    }

    public void appendIncomingMessage(TextMessage msg) {
        if (msg == null || currentUser == null || msg.getSender() == null) {
            return;
        }
        String partner = msg.getSender();
        conversations.computeIfAbsent(partner, p -> new ArrayList<>()).add(msg);
        saveMessageAsync(currentUser, partner, msg);
        if (partner.equals(activePartner)) {
            chatArea.appendText(formatMessage(msg));
        }
    }

    public String getActivePartner() {
        return activePartner;
    }

    public void setDisconnected(String reason) {
        disconnected = true;
        setInputEnabled(false);
        headerLabel.setText(reason != null ? reason : "Disconnected from server");
    }

    public void shutdown() {
        storageExecutor.shutdown();
    }

    private void handleSend() {
        if (disconnected || currentUser == null || activePartner == null) {
            return;
        }
        String text = messageInput.getText().trim();
        if (text.isEmpty()) {
            return;
        }

        TextMessage msg = new TextMessage(currentUser, activePartner, text);
        conversations.computeIfAbsent(activePartner, p -> new ArrayList<>()).add(msg);
        chatArea.appendText(formatMessage(msg));
        messageInput.clear();

        saveMessageAsync(currentUser, activePartner, msg);
        if (onSendMessage != null) {
            onSendMessage.accept(msg);
        }
    }

    private void saveMessageAsync(String user, String partner, TextMessage msg) {
        if (storageExecutor.isShutdown()) {
            return;
        }
        try {
            storageExecutor.execute(() -> FileStorage.saveMessage(user, partner, msg));
        } catch (RejectedExecutionException e) {
            System.err.println("Could not schedule history save: " + e.getMessage());
        }
    }

    private void renderConversation(List<TextMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (TextMessage msg : messages) {
            sb.append(formatMessage(msg));
        }
        chatArea.setText(sb.toString());
        chatArea.positionCaret(chatArea.getLength());
    }

    private void setInputEnabled(boolean enabled) {
        messageInput.setDisable(!enabled);
        sendButton.setDisable(!enabled);
    }

    private String formatMessage(TextMessage msg) {
        String time = Instant.ofEpochMilli(msg.getTimestamp())
                .atZone(ZoneId.systemDefault())
                .format(TIME_FORMAT);
        return "[" + time + "] " + msg.getSender() + ": " + msg.getText() + "\n";
    }
}
