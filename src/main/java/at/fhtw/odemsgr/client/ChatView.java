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

import java.io.IOException;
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
import java.util.function.Consumer;

public class ChatView extends BorderPane {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final Consumer<TextMessage> onSendMessage;
    private final Label headerLabel = new Label("Select a contact to start chatting");
    private final TextArea chatArea = new TextArea();
    private final TextField messageInput = new TextField();
    private final Button sendButton = new Button("Send");

    private final Map<String, List<TextMessage>> conversations = new HashMap<>();
    private final Set<String> loadedConversations = new HashSet<>();
    private final Set<TextMessage> unsavedGroupMessages = new HashSet<>();
    // Finish queued writes after shutdown without blocking the JavaFX thread.
    private final ExecutorService storageExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("ChatView-Storage").daemon(false).factory());
    private String currentUser;
    private String activePartner;
    private boolean activeIsGroup = false;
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
        this.activeIsGroup = false;
        this.disconnected = false;
        conversations.clear();
        loadedConversations.clear();
        unsavedGroupMessages.clear();
        messageInput.clear();
        chatArea.clear();
        headerLabel.setText("Logged in as " + username + " — select a contact");
        setInputEnabled(false);
    }

    public void setStatusText(String status) {
        headerLabel.setText(status);
    }

    public void openConversation(String partner) {
        openConversation(partner, false);
    }

    public void openConversation(String target, boolean isGroup) {
        if (target == null || target.isBlank() || currentUser == null || (!isGroup && target.equals(currentUser))) {
            return;
        }
        String key = conversationKey(target, isGroup);
        if (storageExecutor.isShutdown()) {
            return;
        }
        boolean sameChat = target.equals(activePartner) && isGroup == activeIsGroup;
        if (sameChat && loadedConversations.contains(key)) {
            return;
        }
        if (!sameChat) {
            messageInput.clear();
        }
        activePartner = target;
        activeIsGroup = isGroup;
        if (!disconnected) {
            headerLabel.setText((isGroup ? "Group: " : "Chat with ") + target);
            setInputEnabled(true);
        }

        List<TextMessage> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
        renderConversation(messages);
        if (loadedConversations.add(key)) {
            loadHistoryAsync(currentUser, target, isGroup, messages);
        }
    }

    public void closeGroup(String group) {
        if (activeIsGroup && activePartner.equals(group)) {
            activePartner = null;
            activeIsGroup = false;
            chatArea.clear();
            messageInput.clear();
            setInputEnabled(false);
            headerLabel.setText("You are no longer a member of " + group);
        }
    }

    private void loadHistoryAsync(String user, String target, boolean isGroup, List<TextMessage> messages) {
        String key = conversationKey(target, isGroup);
        // Earlier successful saves are already on disk. Keep later arrivals, even identical texts.
        int previousCount = messages.size();
        storageExecutor.execute(() -> {
            try {
                List<TextMessage> history = isGroup
                        ? GroupHistoryStorage.loadHistory(user, target)
                        : FileStorage.loadHistory(user, target);
                Platform.runLater(() -> {
                    // A new login creates a different list, even for the same username.
                    if (conversations.get(key) != messages || history.isEmpty()) {
                        return;
                    }
                    messages.subList(0, previousCount).removeIf(msg -> !unsavedGroupMessages.contains(msg));
                    messages.addAll(0, history);
                    if (target.equals(activePartner) && isGroup == activeIsGroup) {
                        renderConversation(messages);
                    }
                });
            } catch (IOException e) {
                System.err.println("Could not load group history: " + e.getMessage());
                Platform.runLater(() -> {
                    if (conversations.get(key) == messages) {
                        loadedConversations.remove(key);
                    }
                });
            }
        });
    }

    public void appendIncomingMessage(TextMessage msg) {
        if (msg == null || currentUser == null || msg.getSender() == null || msg.getSender().isBlank()
                || msg.getText() == null || msg.getText().isBlank() || msg.getTimestamp() < 0
                || msg.getReceiver() == null || msg.getReceiver().isBlank()
                || currentUser.equals(msg.getSender()) || (!msg.isGroup() && !currentUser.equals(msg.getReceiver()))) {
            return;
        }
        String target = msg.isGroup() ? msg.getReceiver() : msg.getSender();
        appendMessage(target, msg);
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
        setInputEnabled(false);
        storageExecutor.shutdown();
    }

    private void handleSend() {
        if (disconnected || storageExecutor.isShutdown() || currentUser == null || activePartner == null) {
            return;
        }
        String text = messageInput.getText().trim();
        if (text.isBlank()) {
            return;
        }

        TextMessage msg = new TextMessage(currentUser, activePartner, text, activeIsGroup);
        appendMessage(activePartner, msg);
        messageInput.clear();
        if (onSendMessage != null) {
            onSendMessage.accept(msg);
        }
    }

    private void appendMessage(String target, TextMessage msg) {
        if (storageExecutor.isShutdown()) {
            return;
        }
        String key = conversationKey(target, msg.isGroup());
        List<TextMessage> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
        messages.add(msg);
        if (target.equals(activePartner) && msg.isGroup() == activeIsGroup) {
            chatArea.appendText(formatMessage(msg));
        }
        saveMessageAsync(currentUser, target, msg, messages);
    }

    private void saveMessageAsync(String user, String target, TextMessage msg, List<TextMessage> messages) {
        storageExecutor.execute(() -> {
            if (!msg.isGroup()) {
                FileStorage.saveMessage(user, target, msg);
                return;
            }
            try {
                GroupHistoryStorage.saveMessage(user, target, msg);
            } catch (IOException e) {
                System.err.println("Could not save group message: " + e.getMessage());
                Platform.runLater(() -> {
                    if (conversations.get(conversationKey(target, true)) == messages) {
                        unsavedGroupMessages.add(msg);
                    }
                });
            }
        });
    }

    private static String conversationKey(String target, boolean isGroup) {
        return (isGroup ? "group:" : "dm:") + target;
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
