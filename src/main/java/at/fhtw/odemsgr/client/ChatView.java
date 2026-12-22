package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.FileChooser;
import javafx.util.Duration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public class ChatView extends BorderPane {
    private final Consumer<Message> onSendMessage;
    private final Label headerLabel = new Label("Select a contact to start chatting");
    private final ChatMessagePane messagePane = new ChatMessagePane(this::handleSaveImage);
    private final TextField messageInput = new TextField();
    private final Button sendImageButton = new Button("Send Image");
    private final Button sendButton = new Button("Send");

    private final Map<String, List<Message>> conversations = new HashMap<>();
    private final Set<String> loadedConversations = new HashSet<>();
    private final Set<Message> unsavedGroupMessages = new HashSet<>();
    // Finish queued writes after shutdown without blocking the JavaFX thread.
    private final ExecutorService storageExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("ChatView-Storage").daemon(false).factory());
    private String currentUser;
    private String activePartner;
    private boolean activeIsGroup = false;
    private boolean disconnected = false;
    private PauseTransition statusResetTimer;

    public ChatView(Consumer<Message> onSendMessage) {
        this.onSendMessage = onSendMessage;

        headerLabel.setPadding(new Insets(8));
        headerLabel.setStyle("-fx-font-weight: bold;");

        messageInput.setPromptText("Type a message...");
        HBox.setHgrow(messageInput, Priority.ALWAYS);
        messageInput.setOnAction(e -> handleSend());
        sendImageButton.setOnAction(e -> handleSendImage());
        sendButton.setOnAction(e -> handleSend());

        HBox inputBar = new HBox(8, messageInput, sendImageButton, sendButton);
        inputBar.setPadding(new Insets(8));

        setTop(headerLabel);
        setCenter(messagePane);
        setBottom(inputBar);

        setInputEnabled(false);
    }

    public void setCurrentUser(String username) {
        stopStatusTimer();
        this.currentUser = username;
        this.activePartner = null;
        this.activeIsGroup = false;
        this.disconnected = false;
        conversations.clear();
        loadedConversations.clear();
        unsavedGroupMessages.clear();
        messageInput.clear();
        messagePane.clear();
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
        stopStatusTimer();
        activePartner = target;
        activeIsGroup = isGroup;
        if (!disconnected) {
            headerLabel.setText(activeHeaderTitle());
            setInputEnabled(true);
        }

        List<Message> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
        messagePane.setMessages(messages);
        if (loadedConversations.add(key)) {
            loadHistoryAsync(currentUser, target, isGroup, messages);
        }
    }

    public void closeGroup(String group) {
        if (activeIsGroup && Objects.equals(activePartner, group)) {
            stopStatusTimer();
            activePartner = null;
            activeIsGroup = false;
            messagePane.clear();
            messageInput.clear();
            setInputEnabled(false);
            headerLabel.setText("You are no longer a member of " + group);
        }
    }

    private void loadHistoryAsync(String user, String target, boolean isGroup, List<Message> messages) {
        String key = conversationKey(target, isGroup);
        // Earlier successful saves are already on disk. Keep later arrivals, even identical texts.
        int previousCount = messages.size();
        storageExecutor.execute(() -> {
            try {
                List<Message> history = isGroup
                        ? GroupHistoryStorage.loadConversation(user, target)
                        : FileStorage.loadConversation(user, target);
                Platform.runLater(() -> {
                    // A new login creates a different list, even for the same username.
                    if (conversations.get(key) != messages || history.isEmpty()) {
                        return;
                    }
                    if (isGroup) {
                        messages.subList(0, previousCount).removeIf(msg -> !unsavedGroupMessages.contains(msg));
                    } else {
                        messages.subList(0, previousCount).clear();
                    }
                    messages.addAll(0, history);
                    if (target.equals(activePartner) && isGroup == activeIsGroup) {
                        messagePane.setMessages(messages);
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

    public void appendIncomingImage(ImageMessage msg) {
        if (msg == null || storageExecutor.isShutdown() || currentUser == null
                || msg.getSender() == null || msg.getReceiver() == null) {
            return;
        }
        String target = msg.isGroup() ? msg.getReceiver() : msg.getSender();
        String key = conversationKey(target, msg.isGroup());
        List<Message> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
        messages.add(msg);
        saveImageAsync(currentUser, target, msg, messages);
        if (msg.isGroup() == activeIsGroup && target.equals(activePartner)) {
            messagePane.appendMessage(msg);
        }
    }

    public String getActivePartner() {
        return activePartner;
    }

    public void setDisconnected(String reason) {
        stopStatusTimer();
        disconnected = true;
        setInputEnabled(false);
        headerLabel.setText(reason != null ? reason : "Disconnected from server");
    }

    public void shutdown() {
        stopStatusTimer();
        setInputEnabled(false);
        storageExecutor.shutdown();
        messagePane.shutdown();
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

    private void handleSendImage() {
        if (disconnected || currentUser == null || activePartner == null || storageExecutor.isShutdown()) {
            return;
        }

        FileChooser chooser = new FileChooser();
        chooser.setTitle("Select Image to Send");
        chooser.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Images (*.png, *.jpg, *.jpeg)", "*.png", "*.jpg", "*.jpeg")
        );
        File file = chooser.showOpenDialog(getScene() != null ? getScene().getWindow() : null);
        if (file == null) {
            return;
        }

        String sender = currentUser;
        String target = activePartner;
        boolean isGroup = activeIsGroup;
        String key = conversationKey(target, isGroup);
        String fileName = file.getName();
        Path sourcePath = file.toPath();

        try {
            storageExecutor.execute(() -> {
                try {
                    byte[] bytes = ImageIOHelper.readAndValidateImage(sourcePath);
                    Platform.runLater(() -> {
                        if (!sender.equals(currentUser) || disconnected) {
                            return;
                        }
                        ImageMessage imgMsg = new ImageMessage(sender, target, fileName, bytes, isGroup);
                        List<Message> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
                        messages.add(imgMsg);
                        saveImageAsync(sender, target, imgMsg, messages);
                        if (target.equals(activePartner) && isGroup == activeIsGroup) {
                            messagePane.appendMessage(imgMsg);
                        }
                        if (onSendMessage != null) {
                            onSendMessage.accept(imgMsg);
                        }
                    });
                } catch (IllegalArgumentException | IOException ex) {
                    Platform.runLater(() -> showErrorAlert("Cannot send image", ex.getMessage()));
                }
            });
        } catch (RejectedExecutionException e) {
            System.err.println("Could not schedule image read: " + e.getMessage());
        }
    }

    private void handleSaveImage(ImageMessage msg) {
        if (msg == null || storageExecutor.isShutdown()) {
            return;
        }

        String initialName = ImageMessage.sanitizeFileName(msg.getFileName());
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Save Image");
        chooser.setInitialFileName(initialName);
        String lower = initialName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG Image (*.png)", "*.png"));
        } else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JPEG Image (*.jpg, *.jpeg)", "*.jpg", "*.jpeg"));
        }
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("All Files", "*.*"));

        File targetFile = chooser.showSaveDialog(getScene() != null ? getScene().getWindow() : null);
        if (targetFile == null) {
            return;
        }

        byte[] bytes = msg.getImageBytes();
        Path targetPath = targetFile.toPath();
        String savedName = targetFile.getName();

        try {
            storageExecutor.execute(() -> {
                try {
                    ImageIOHelper.saveImage(targetPath, bytes);
                    Platform.runLater(() -> showTemporaryStatus("Saved image to " + savedName));
                } catch (IOException ex) {
                    Platform.runLater(() -> showErrorAlert("Could not save image", ex.getMessage()));
                }
            });
        } catch (RejectedExecutionException e) {
            System.err.println("Could not schedule image save: " + e.getMessage());
        }
    }

    private void appendMessage(String target, TextMessage msg) {
        if (storageExecutor.isShutdown()) {
            return;
        }
        String key = conversationKey(target, msg.isGroup());
        List<Message> messages = conversations.computeIfAbsent(key, k -> new ArrayList<>());
        messages.add(msg);
        if (target.equals(activePartner) && msg.isGroup() == activeIsGroup) {
            messagePane.appendMessage(msg);
        }
        saveMessageAsync(currentUser, target, msg, messages);
    }

    private void saveMessageAsync(String user, String target, TextMessage msg, List<Message> messages) {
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

    private void saveImageAsync(String user, String target, ImageMessage msg, List<Message> messages) {
        if (storageExecutor.isShutdown()) {
            return;
        }
        try {
            storageExecutor.execute(() -> {
                if (!msg.isGroup()) {
                    FileStorage.saveImageMessage(user, target, msg);
                    return;
                }
                try {
                    GroupHistoryStorage.saveImageMessage(user, target, msg);
                } catch (IOException | IllegalArgumentException e) {
                    System.err.println("Could not save group image: " + e.getMessage());
                    Platform.runLater(() -> {
                        if (conversations.get(conversationKey(target, true)) == messages) {
                            unsavedGroupMessages.add(msg);
                        }
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            System.err.println("Could not schedule image history save: " + e.getMessage());
        }
    }

    private void showTemporaryStatus(String status) {
        stopStatusTimer();
        headerLabel.setText(status);
        PauseTransition timer = new PauseTransition(Duration.seconds(3));
        timer.setOnFinished(e -> {
            if (!disconnected && status.equals(headerLabel.getText())) {
                headerLabel.setText(activeHeaderTitle());
            }
        });
        statusResetTimer = timer;
        timer.play();
    }

    private void stopStatusTimer() {
        if (statusResetTimer != null) {
            statusResetTimer.stop();
            statusResetTimer = null;
        }
    }

    private String activeHeaderTitle() {
        if (activePartner != null) {
            return (activeIsGroup ? "Group: " : "Chat with ") + activePartner;
        }
        if (currentUser != null) {
            return "Logged in as " + currentUser + " — select a contact";
        }
        return "Select a contact to start chatting";
    }
    private void setInputEnabled(boolean enabled) {
        messageInput.setDisable(!enabled);
        sendImageButton.setDisable(!enabled);
        sendButton.setDisable(!enabled);
    }

    private void showErrorAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR, message);
        alert.setTitle(title);
        alert.setHeaderText(null);
        if (getScene() != null && getScene().getWindow() != null) {
            alert.initOwner(getScene().getWindow());
        }
        alert.showAndWait();
    }

    private static String conversationKey(String target, boolean isGroup) {
        return (isGroup ? "group:" : "dm:") + target;
    }
}
