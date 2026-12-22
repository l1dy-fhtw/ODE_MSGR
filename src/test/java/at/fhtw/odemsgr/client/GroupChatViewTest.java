package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Run from an empty temporary working directory, then run again with "reload". */
public class GroupChatViewTest {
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
                view.openConversation("Dio");
                view.closeGroup("Dio");
                check("Dio".equals(view.getActivePartner()), "Removal closed the direct chat");
                return null;
            });
            expectLines(List.of("Dio: private", "Geldon: reply"));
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

    private static void exerciseChats() {
        view.openConversation("Dio");
        view.appendIncomingMessage(new TextMessage("Dio", "Geldon", "private"));
        view.appendIncomingMessage(new TextMessage("Dio", "Dio", "before", true));
        check(pane().getRenderedTextLines().stream().noneMatch(line -> line.contains("before")), "Group text leaked into direct chat");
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
            actual = fx(() -> pane().getRenderedTextLines().stream()
                    .map(line -> {
                        check(line.matches("^\\[\\d{2}:\\d{2}] .*"), "Missing time");
                        return line.substring(8);
                    }).toList());
            if (actual.equals(expected)) {
                return;
            }
            Thread.sleep(20);
        } while (System.nanoTime() < end);
        throw new AssertionError("Expected " + expected + ", got " + actual);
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
