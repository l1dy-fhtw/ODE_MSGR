package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Run from an empty temporary working directory, then run again with "reload". */
public class GroupChatViewTest {
    private static final byte[] VALID_PNG = new byte[] {
        (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, (byte) 0xC4,
        (byte) 0x89, 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
        0x54, 0x78, (byte) 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, (byte) 0xB4, 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, (byte) 0xAE,
        0x42, 0x60, (byte) 0x82
    };
    private static final List<TextMessage> sent = new ArrayList<>();
    private static ChatView view;

    public static void main(String[] args) throws Exception {
        boolean reload = args.length == 1 && args[0].equals("reload");
        if (!reload) {
            check(!Files.exists(Path.of("data")), "Use a fresh test directory");
            GroupHistoryStorage.saveMessage("Geldon", "Dio", new TextMessage("Daniel", "Dio", "old", true, 1));
            GroupHistoryStorage.saveMessage("Geldon", "Gruppe3", new TextMessage("Daniel", "Gruppe3", "start", true, 1));
        }
        Platform.startup(() -> Platform.setImplicitExit(false));
        try {
            if (!reload) {
                checkFailedDirectSaves();
            }
            checkOfflineContacts(reload);
            // Hold the storage lock so the FX actions run while the worker is waiting.
            synchronized (GroupHistoryStorage.class) {
                fx(() -> {
                    view = new ChatView(msg -> sent.add((TextMessage) msg));
                    view.setCurrentUser("Geldon");
                    if (!reload) {
                        exerciseChats();
                    }
                    view.openConversation("Gruppe3", true);
                    return null;
                });
            }
            expectLines(List.of("Daniel: start", "Dio: team", "Dio: same", "Dio: same"));
            fx(() -> {
                view.openConversation("Dio", true);
                return null;
            });
            expectLines(reload
                    ? List.of("Daniel: old", "Dio: before", "Daniel: during", "Geldon: group", "Geldon: last")
                    : List.of("Daniel: old", "Dio: before", "Daniel: during", "Geldon: group"));
            fx(() -> {
                List<Node> nodes = pane().getRenderedNodes();
                List<String> headers = imageHeaders();
                check(headers.size() == 1 && headers.getFirst().contains("team.png"),
                        "Expected group image card alongside history, got " + headers);
                int oldIdx = -1;
                int imgIdx = -1;
                int beforeIdx = -1;
                for (int i = 0; i < nodes.size(); i++) {
                    Node node = nodes.get(i);
                    if (node instanceof TextArea area) {
                        if (area.getText().contains("Daniel: old")) {
                            oldIdx = i;
                        }
                        if (area.getText().contains("Dio: before")) {
                            beforeIdx = i;
                        }
                    } else if (node instanceof VBox card && !card.getChildren().isEmpty()
                            && card.getChildren().getFirst() instanceof Label header
                            && header.getText().contains("team.png")) {
                        imgIdx = i;
                    }
                }
                check(oldIdx >= 0 && imgIdx > oldIdx && beforeIdx > imgIdx,
                        "Expected Daniel: old -> team.png -> Dio: before, got indices "
                                + oldIdx + ", " + imgIdx + ", " + beforeIdx);
                return null;
            });
            fx(() -> {
                view.openConversation("Dio");
                view.closeGroup("Dio");
                check("Dio".equals(view.getActivePartner()), "Removal closed the direct chat");
                return null;
            });
            expectLines(List.of("Dio: private", "Geldon: reply"));
            fx(() -> {
                check(imageHeaders().isEmpty(), "Group image leaked into direct chat after switch");
                return null;
            });
            if (!reload) {
                fx(() -> {
                    view.openConversation("Dio", true);
                    view.closeGroup("Dio");
                    check(view.getActivePartner() == null
                            && input().isDisabled() && pane().getRenderedTextLines().isEmpty(), "Removal left group active");
                    view.setCurrentUser("Daniel");
                    view.openConversation("Dio", true);
                    check(pane().getRenderedTextLines().isEmpty(), "Previous user's history visible");
                    view.setCurrentUser("Geldon");
                    view.openConversation("Dio", true);
                    send("last");
                    view.shutdown();
                    view = null;
                    return null;
                });
            }
            fx(() -> {
                verifyThousandMessagesPerformance();
                return null;
            });
        } finally {
            fx(() -> {
                if (view != null) {
                    view.shutdown();
                }
                return null;
            });
            Platform.exit();
        }
        System.out.println("GROUP CHAT VIEW PASSED: " + (reload ? "reload" : "write"));
    }

    private static void checkOfflineContacts(boolean reload) throws Exception {
        String partner = "Eva|50%";
        if (!reload) {
            FileStorage.saveMessage("Bob", partner, new TextMessage("Bob", partner, "sent"));
            FileStorage.saveMessage("Other", "Bob", new TextMessage("Other", "Bob", "other user's copy"));
            check(FileStorage.saveImageMessage("Bob", "Cara",
                    new ImageMessage("Cara", "Bob", "photo.png", VALID_PNG, false)), "Image history");
        }
        check(List.copyOf(FileStorage.loadChatPartners("Bob")).equals(List.of("Cara", partner)),
                "Missing local chat or another user's history exposed");
        ContactList contacts = fx(() -> {
            ContactList list = new ContactList();
            list.loadFor("Bob");
            list.setOnline(List.of("Cara", "OnlineOnly"));
            list.remember("Alice");
            list.remember("Alice");
            return list;
        });
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!fx(() -> contacts.getItems().contains(partner))) {
            check(System.nanoTime() < end, "Offline history was not loaded");
            Thread.sleep(20);
        }
        fx(() -> {
            check(contacts.getItems().equals(List.of("Cara", "OnlineOnly", "Alice", partner)),
                    "History replaced a new contact or duplicated an online user");
            contacts.getSelectionModel().select("Alice");
            contacts.setOnline(List.of("Alice"));
            contacts.setOnline(List.of());
            check(contacts.getItems().equals(List.of("Alice", "Cara", partner))
                    && "Alice".equals(contacts.getSelectionModel().getSelectedItem()), "Status change lost chat");
            return null;
        });
    }

    private static void checkFailedDirectSaves() throws Exception {
        check(FileStorage.trySaveMessage("Geldon", "Eva", new TextMessage("Eva", "Geldon", "old", 1)),
                "Could not seed direct history");
        Path lock;
        try (var files = Files.list(Path.of("data", "chats"))) {
            lock = files.filter(path -> path.toString().endsWith(".txt.lock")).findFirst().orElseThrow();
        }
        Files.delete(lock);
        Files.createDirectory(lock);
        try {
            fx(() -> {
                view = new ChatView(msg -> {});
                view.setCurrentUser("Geldon");
                view.appendIncomingMessage(new TextMessage("Eva", "Geldon", "keep me", 2));
                view.appendIncomingImage(new ImageMessage("Eva", "Geldon", "keep.png", VALID_PNG, false, 3));
                // A successful write for a different contact runs after both failed writes.
                view.appendIncomingMessage(new TextMessage("Marker", "Geldon", "done", 4));
                return null;
            });
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (FileStorage.loadHistory("Geldon", "Marker").isEmpty()) {
                check(System.nanoTime() < end, "Storage worker did not finish");
                Thread.sleep(20);
            }
        } finally {
            Files.delete(lock);
        }
        check(FileStorage.loadConversation("Geldon", "Eva").size() == 1, "Expected failed saves");
        fx(() -> {
            view.openConversation("Eva");
            return null;
        });
        expectLines(List.of("Eva: old", "Eva: keep me"));
        fx(() -> {
            List<String> headers = imageHeaders();
            check(headers.size() == 1 && headers.getFirst().contains("keep.png"), "Lost unsaved DM image");
            view.shutdown();
            view = null;
            return null;
        });
    }

    private static void exerciseChats() {
        view.openConversation("Dio");
        view.appendIncomingMessage(new TextMessage("Dio", "Geldon", "private"));
        view.appendIncomingMessage(new TextMessage("Dio", "Dio", "before", true));
        check(pane().getRenderedTextLines().stream().noneMatch(line -> line.contains("before")), "Group text leaked into direct chat");
        view.appendIncomingImage(new ImageMessage("Dio", "Dio", "team.png", VALID_PNG, true, 4));
        check(imageHeaders().isEmpty(), "Group image leaked into direct chat");
        view.appendIncomingMessage(new TextMessage("Dio", "Gruppe3", "team", true, 2));
        check(pane().getRenderedTextLines().size() == 1, "Gruppe3 leaked into Dio's private chat");
        send("reply");
        view.openConversation("Gruppe3", true);
        view.appendIncomingMessage(new TextMessage("Dio", "Gruppe3", "same", true, 3));
        view.appendIncomingMessage(new TextMessage("Dio", "Gruppe3", "same", true, 3));
        view.openConversation("Dio");
        input().setText("private draft");
        view.openConversation("Dio", true);
        check(input().getText().isEmpty(), "Private draft carried into group");
        view.appendIncomingMessage(new TextMessage("Daniel", "Dio", "during", true));
        send("group");
        view.appendIncomingMessage(sent.getLast()); // Simulate an unexpected server echo.
        for (int i = 0; i < 10; i++) {
            view.openConversation("Dio");
            view.openConversation("Dio", true);
        }
        view.openConversation("Dio");
        check(sent.size() == 2 && !sent.getFirst().isGroup() && sent.getLast().isGroup()
                && sent.getLast().getReceiver().equals("Dio"), "Wrong outgoing messages");
    }

    private static void expectLines(List<String> expected) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        List<String> actual;
        do {
            actual = fx(() -> {
                List<String> lines = new ArrayList<>();
                for (Node node : pane().getRenderedNodes()) {
                    if (node instanceof TextArea area) {
                        check(!area.isEditable(), "Chat text must remain read-only");
                        check(area.getStyle().contains("-fx-text-fill: -fx-text-base-color;"),
                                "Chat text missing readable -fx-text-fill style");
                        if (!area.getText().isEmpty()) {
                            for (String line : area.getText().lines().toList()) {
                                check(line.matches("^\\[\\d{2}:\\d{2}] .*"), "Missing time");
                                lines.add(line.substring(8));
                            }
                        }
                    }
                }
                return lines;
            });
            if (actual.equals(expected)) {
                return;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < end);
        throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void verifyThousandMessagesPerformance() {
        ChatMessagePane perfPane = new ChatMessagePane(null);
        try {
            List<Message> many = new ArrayList<>(1000);
            for (int i = 0; i < 1000; i++) {
                many.add(new TextMessage("Alice", "Team", "msg " + i, true, i));
            }
            long startNs = System.nanoTime();
            perfPane.setMessages(many);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            check(perfPane.getRenderedNodes().size() == 1,
                    "Expected 1 coalesced TextArea, got " + perfPane.getRenderedNodes().size());
            check(perfPane.getRenderedNodes().getFirst() instanceof TextArea,
                    "Expected TextArea node");
            check(perfPane.getRenderedTextLines().size() == 1000,
                    "Expected 1000 rendered lines, got " + perfPane.getRenderedTextLines().size());
            check(elapsedMs < 500, "Rendering 1000 messages took too long: " + elapsedMs + " ms");
            System.out.println("1000-message render time: " + elapsedMs + " ms");
        } finally {
            perfPane.shutdown();
        }
    }

    private static List<String> imageHeaders() {
        List<String> headers = new ArrayList<>();
        for (Node node : pane().getRenderedNodes()) {
            if (node instanceof VBox card && !card.getChildren().isEmpty()
                    && card.getChildren().getFirst() instanceof Label header) {
                headers.add(header.getText());
            }
        }
        return headers;
    }

    private static ChatMessagePane pane() {
        return (ChatMessagePane) view.getCenter();
    }

    private static TextField input() {
        return (TextField) ((HBox) view.getBottom()).getChildren().getFirst();
    }

    private static void send(String text) {
        input().setText(text);
        ((Button) ((HBox) view.getBottom()).getChildren().getLast()).fire();
    }

    private static <T> T fx(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
