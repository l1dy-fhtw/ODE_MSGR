package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Run main without arguments to test a normal JavaFX shutdown and a fresh JVM reload. */
public class ChatShutdownTest {
    private static final int COUNT = 50;
    private static final String USER = "Alice";
    private static final String CONTACT = "Bob";
    private static final String GROUP = "Team";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            runIsolated();
            return;
        }
        check(Files.isSameFile(Path.of("."), Path.of(args[0])), "Unexpected test directory");
        switch (args[1]) {
            case "write" -> {
                check(!Files.exists(Path.of("data")), "Expected an empty test directory");
                // The first direct save blocks the shared queue until JavaFX has called ChatApp.stop().
                synchronized (FileStorage.class) {
                    Application.launch(ShutdownApp.class);
                }
            }
            case "reload" -> {
                verify(FileStorage.loadHistory(USER, CONTACT), false);
                verify(GroupHistoryStorage.loadHistory(USER, GROUP), true);
            }
            default -> throw new IllegalArgumentException("Unknown test phase");
        }
    }

    public static class ShutdownApp extends ChatApp {
        @Override
        public void start(Stage stage) {
            ChatView view = appView();
            view.setCurrentUser(USER);
            for (int i = 0; i < COUNT; i++) {
                view.appendIncomingMessage(message(i, false));
                view.appendIncomingMessage(message(i, true));
            }
            Platform.exit();
        }

        // Exercise the real stop() without a network login or a test-only getter in ChatApp.
        private ChatView appView() {
            try {
                var field = ChatApp.class.getDeclaredField("chatView");
                field.setAccessible(true);
                return (ChatView) field.get(this);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Could not access the application's ChatView", e);
            }
        }
    }

    private static TextMessage message(int index, boolean group) {
        String text = (group ? "Group " : "Direct ") + index;
        return new TextMessage(CONTACT, group ? GROUP : USER, text, group, 1_700_000_000_000L + index);
    }

    private static void verify(List<TextMessage> history, boolean group) {
        String chat = group ? GROUP : CONTACT;
        check(history.size() == COUNT, chat + ": expected " + COUNT + " messages, got " + history.size());
        for (int i = 0; i < COUNT; i++) {
            TextMessage expected = message(i, group);
            TextMessage actual = history.get(i);
            check(actual.isGroup() == group && actual.getTimestamp() == expected.getTimestamp()
                            && expected.getSender().equals(actual.getSender())
                            && expected.getReceiver().equals(actual.getReceiver())
                            && expected.getText().equals(actual.getText()),
                    chat + ": missing, duplicate or incorrect message at index " + i);
        }
        System.out.println(chat + ": all " + COUNT + " messages restored exactly once");
    }

    private static void runIsolated() throws Exception {
        Path dir = Files.createTempDirectory("ode-chat-shutdown-");
        try {
            runPhase(dir, "write");
            runPhase(dir, "reload");
        } finally {
            try (var files = Files.walk(dir)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
        }
    }

    private static void runPhase(Path dir, String phase) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        String cacheDir = System.getProperty("javafx.cachedir");
        if (cacheDir != null && !cacheDir.isBlank()) {
            command.add("-Djavafx.cachedir=" + Path.of(cacheDir).toAbsolutePath());
        }
        String modules = System.getProperty("jdk.module.path");
        if (modules != null && !modules.isBlank()) {
            command.addAll(List.of("--module-path", absolutePaths(modules), "--add-modules", "javafx.controls"));
        }
        command.addAll(List.of("-cp", absolutePaths(System.getProperty("java.class.path")),
                ChatShutdownTest.class.getName(), dir.toString(), phase));
        Process process = new ProcessBuilder(command).directory(dir.toFile()).inheritIO().start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly().waitFor();
            throw new AssertionError(phase + " timed out");
        }
        check(process.exitValue() == 0, phase + " failed");
    }

    private static String absolutePaths(String paths) {
        return Arrays.stream(paths.split(File.pathSeparator))
                .map(entry -> Path.of(entry).toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator));
    }

    private static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
