package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.VBox;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

public class ChatMessagePane extends ScrollPane {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final double THUMBNAIL_MAX_SIZE = 220.0;

    private final VBox messageContainer = new VBox(8);
    private final Consumer<ImageMessage> onSaveImage;

    public ChatMessagePane(Consumer<ImageMessage> onSaveImage) {
        this.onSaveImage = onSaveImage;

        messageContainer.setPadding(new Insets(8));
        messageContainer.setFillWidth(true);

        setContent(messageContainer);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
    }

    public void clear() {
        messageContainer.getChildren().clear();
    }

    public void setMessages(List<Message> messages) {
        messageContainer.getChildren().clear();
        if (messages != null) {
            for (Message msg : messages) {
                if (msg != null) {
                    messageContainer.getChildren().add(createMessageNode(msg));
                }
            }
        }
        scrollToBottom();
    }

    public void appendMessage(Message msg) {
        if (msg == null) {
            return;
        }
        messageContainer.getChildren().add(createMessageNode(msg));
        scrollToBottom();
    }

    private Node createMessageNode(Message msg) {
        if (msg instanceof TextMessage textMsg) {
            Label label = new Label("[" + formatTime(textMsg.getTimestamp()) + "] "
                    + textMsg.getSender() + ": " + textMsg.getText());
            label.setWrapText(true);
            label.setMaxWidth(Double.MAX_VALUE);
            return label;
        }
        if (msg instanceof ImageMessage imageMsg) {
            return createImageCard(imageMsg);
        }
        Label fallback = new Label(msg.formatForLog());
        fallback.setWrapText(true);
        fallback.setMaxWidth(Double.MAX_VALUE);
        return fallback;
    }

    private Node createImageCard(ImageMessage msg) {
        VBox card = new VBox(6);
        card.setPadding(new Insets(8));
        card.setStyle("-fx-background-color: #f4f6f8; -fx-border-color: #d0d7de; -fx-border-radius: 6; -fx-background-radius: 6;");

        Label header = new Label("[" + formatTime(msg.getTimestamp()) + "] "
                + msg.getSender() + " — " + msg.getFileName()
                + " (" + ImageIOHelper.formatFileSize(msg.getImageSize()) + ")");
        header.setWrapText(true);
        header.setStyle("-fx-font-weight: bold;");

        Image image = new Image(
                new ByteArrayInputStream(msg.getImageBytes()),
                THUMBNAIL_MAX_SIZE,
                THUMBNAIL_MAX_SIZE,
                true,
                true
        );
        Node preview;
        if (!image.isError() && image.getWidth() > 0) {
            ImageView imageView = new ImageView(image);
            imageView.setPreserveRatio(true);
            preview = imageView;
        } else {
            preview = new Label("[Image preview unavailable]");
        }

        Button saveButton = new Button("Save Image...");
        saveButton.setOnAction(e -> {
            if (onSaveImage != null) {
                onSaveImage.accept(msg);
            }
        });

        card.getChildren().addAll(header, preview, saveButton);
        return card;
    }

    private void scrollToBottom() {
        Platform.runLater(() -> setVvalue(1.0));
    }

    private String formatTime(long timestamp) {
        return Instant.ofEpochMilli(timestamp)
                .atZone(ZoneId.systemDefault())
                .format(TIME_FORMAT);
    }
}
