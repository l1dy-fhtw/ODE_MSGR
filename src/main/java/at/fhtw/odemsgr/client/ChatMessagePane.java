package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public class ChatMessagePane extends ScrollPane {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final double THUMBNAIL_MAX_SIZE = 220.0;
    private static final String SELECTABLE_TEXT_STYLE =
            "-fx-background-color: transparent;"
                    + " -fx-control-inner-background: transparent;"
                    + " -fx-text-fill: -fx-text-base-color;"
                    + " -fx-background-insets: 0;"
                    + " -fx-padding: 0;"
                    + " -fx-border-width: 0;"
                    + " -fx-focus-color: transparent;"
                    + " -fx-faint-focus-color: transparent;";

    private final VBox messageContainer = new VBox(8);
    private final Consumer<ImageMessage> onSaveImage;
    private final ExecutorService imageDecoder = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ChatMessagePane-ImageDecoder");
        t.setDaemon(true);
        return t;
    });
    private final Map<ImageMessage, Image> thumbnailCache = new WeakHashMap<>();
    private final List<ChangeListener<Number>> widthListeners = new ArrayList<>();
    private long renderGeneration = 0;
    private TextArea activeTextBlock;
    private Runnable activeTextHeightUpdater;
    private boolean scrollPending = false;

    public ChatMessagePane(Consumer<ImageMessage> onSaveImage) {
        this.onSaveImage = onSaveImage;

        messageContainer.setPadding(new Insets(8));
        messageContainer.setFillWidth(true);

        setContent(messageContainer);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
    }

    public void clear() {
        renderGeneration++;
        detachWidthListeners();
        resetActiveTextBlock();
        messageContainer.getChildren().clear();
    }

    public void setMessages(List<Message> messages) {
        renderGeneration++;
        detachWidthListeners();
        resetActiveTextBlock();
        messageContainer.getChildren().clear();
        if (messages != null) {
            StringBuilder textBuffer = new StringBuilder();
            for (Message msg : messages) {
                if (msg == null) {
                    continue;
                }
                if (msg instanceof ImageMessage imageMsg) {
                    flushTextBuffer(textBuffer);
                    messageContainer.getChildren().add(createImageCard(imageMsg));
                    resetActiveTextBlock();
                } else {
                    if (!textBuffer.isEmpty()) {
                        textBuffer.append('\n');
                    }
                    textBuffer.append(formatTextLine(msg));
                }
            }
            flushTextBuffer(textBuffer);
        }
        scrollToBottom();
    }

    public void appendMessage(Message msg) {
        if (msg == null) {
            return;
        }
        if (msg instanceof ImageMessage imageMsg) {
            messageContainer.getChildren().add(createImageCard(imageMsg));
            resetActiveTextBlock();
        } else {
            String line = formatTextLine(msg);
            if (activeTextBlock != null) {
                activeTextBlock.appendText("\n" + line);
                activeTextHeightUpdater.run();
            } else {
                addTextBlock(line);
            }
        }
        scrollToBottom();
    }

    public void shutdown() {
        imageDecoder.shutdownNow();
    }

    List<String> getRenderedTextLines() {
        List<String> lines = new ArrayList<>();
        for (Node node : messageContainer.getChildren()) {
            if (node instanceof TextArea area && !area.getText().isEmpty()) {
                area.getText().lines().forEach(lines::add);
            }
        }
        return lines;
    }

    List<Node> getRenderedNodes() {
        return List.copyOf(messageContainer.getChildren());
    }

    private void resetActiveTextBlock() {
        activeTextBlock = null;
        activeTextHeightUpdater = null;
    }

    private void flushTextBuffer(StringBuilder textBuffer) {
        if (!textBuffer.isEmpty()) {
            addTextBlock(textBuffer.toString());
            textBuffer.setLength(0);
        }
    }

    private String formatTextLine(Message msg) {
        if (msg instanceof TextMessage textMsg) {
            return "[" + formatTime(textMsg.getTimestamp()) + "] "
                    + textMsg.getSender() + ": " + textMsg.getText();
        }
        return msg.formatForLog();
    }

    private TextArea addTextBlock(String content) {
        TextArea area = new TextArea(content);
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(1);
        area.setFocusTraversable(false);
        area.setMaxWidth(Double.MAX_VALUE);
        area.setStyle(SELECTABLE_TEXT_STYLE);

        Text measure = new Text(content);
        measure.fontProperty().bind(area.fontProperty());
        Runnable updateHeight = () -> {
            measure.setText(area.getText());
            double wrapWidth = Math.max(100.0, messageContainer.getWidth() - 32.0);
            measure.setWrappingWidth(wrapWidth);
            double height = Math.ceil(measure.getLayoutBounds().getHeight()) + 12.0;
            area.setMinHeight(height);
            area.setPrefHeight(height);
            area.setMaxHeight(height);
        };
        ChangeListener<Number> listener = (obs, oldVal, newVal) -> updateHeight.run();
        widthListeners.add(listener);
        messageContainer.widthProperty().addListener(listener);
        updateHeight.run();
        Platform.runLater(updateHeight);

        messageContainer.getChildren().add(area);
        activeTextBlock = area;
        activeTextHeightUpdater = updateHeight;
        return area;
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

        Node preview;
        Image cached = thumbnailCache.get(msg);
        if (cached != null) {
            ImageView imageView = new ImageView(cached);
            imageView.setPreserveRatio(true);
            preview = imageView;
        } else {
            StackPane previewSlot = new StackPane(new Label("Loading preview..."));
            previewSlot.setAlignment(Pos.CENTER_LEFT);
            previewSlot.setMinHeight(32);

            long expectedGen = renderGeneration;
            byte[] rawBytes = msg.getImageBytes();
            if (!imageDecoder.isShutdown()) {
                try {
                    imageDecoder.execute(() -> {
                        Image decoded = new Image(
                                new ByteArrayInputStream(rawBytes),
                                THUMBNAIL_MAX_SIZE,
                                THUMBNAIL_MAX_SIZE,
                                true,
                                true
                        );
                        Platform.runLater(() -> {
                            if (!decoded.isError() && decoded.getWidth() > 0) {
                                thumbnailCache.put(msg, decoded);
                                if (expectedGen == renderGeneration) {
                                    ImageView imageView = new ImageView(decoded);
                                    imageView.setPreserveRatio(true);
                                    previewSlot.getChildren().setAll(imageView);
                                    scrollToBottom();
                                }
                            } else if (expectedGen == renderGeneration) {
                                previewSlot.getChildren().setAll(new Label("[Image preview unavailable]"));
                            }
                        });
                    });
                } catch (RejectedExecutionException e) {
                    previewSlot.getChildren().setAll(new Label("[Image preview unavailable]"));
                }
            } else {
                previewSlot.getChildren().setAll(new Label("[Image preview unavailable]"));
            }
            preview = previewSlot;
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

    private void detachWidthListeners() {
        for (ChangeListener<Number> listener : widthListeners) {
            messageContainer.widthProperty().removeListener(listener);
        }
        widthListeners.clear();
    }

    private void scrollToBottom() {
        if (scrollPending) {
            return;
        }
        scrollPending = true;
        Platform.runLater(() -> {
            scrollPending = false;
            applyCss();
            layout();
            setVvalue(1.0);
        });
    }

    private String formatTime(long timestamp) {
        return Instant.ofEpochMilli(timestamp)
                .atZone(ZoneId.systemDefault())
                .format(TIME_FORMAT);
    }
}
