package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.GroupMessage;
import at.fhtw.odemsgr.model.ImageMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import at.fhtw.odemsgr.model.TextMessage;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import java.util.List;

public class ChatApp extends Application {
    private final ServerConnection connection = new ServerConnection();
    private final ContactList contactList = new ContactList();
    private final ChatView chatView = new ChatView(connection::send);
    private final GroupView groupView = new GroupView(connection::send);
    private String host;
    private int port;
    private final LoginView loginView = new LoginView((user, password) -> startSession(user, password, host, port));
    private BorderPane chatRoot;
    private String currentUser;
    private Stage primaryStage;

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        host = resolveParam("host", "chat.host", "localhost");
        port = parsePort(resolveParam("port", "chat.port", "5555"), 5555);

        contactList.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> {
            if (selected != null) {
                contactList.remember(selected);
                groupView.clearSelection();
                chatView.openConversation(selected);
            }
        });

        groupView.onGroupSelected(group -> {
            contactList.getSelectionModel().clearSelection();
            chatView.openConversation(group, true);
        });

        chatRoot = new BorderPane(chatView, null, groupView, null, contactList);
        stage.setTitle("ODE_MSGR");
        stage.setScene(new Scene(loginView, 880, 480));
        stage.show();

        String user = resolveParam("user", "chat.user", null);
        if (user != null && !user.isBlank()) {
            loginView.showConnecting();
            startSession(user.trim(), resolveParam("password", "chat.password", ""), host, port);
        }
    }

    private void startSession(String username, String password, String host, int port) {
        this.currentUser = username;
        chatView.setStatusText("Connecting to " + host + ":" + port + "...");
        connection.connectAsync(
                host,
                port,
                this::handleIncoming,
                () -> {
                    chatView.setCurrentUser(username);
                    groupView.setCurrentUser(username);
                    connection.send(new SystemMessage(MessageType.LOGIN, username, password, true, null));
                },
                this::handleDisconnect
        );
    }

    private void handleDisconnect(String reason) {
        loginView.showError(reason);
        chatView.setDisconnected(reason);
        groupView.setDisable(true);
    }

    private void handleLoginResponse(SystemMessage response) {
        if (response.isSuccess()) {
            contactList.loadFor(currentUser);
            primaryStage.setTitle("ODE_MSGR - " + currentUser);
            primaryStage.getScene().setRoot(chatRoot);
        } else {
            connection.disconnect();
            loginView.showError(response.getInfo());
        }
    }

    private void handleIncoming(Message msg) {
        if (msg == null) {
            return;
        }
        switch (msg.getType()) {
            case LOGIN -> handleLoginResponse((SystemMessage) msg);
            case CONTACT_LIST -> {
                List<String> contacts = ((SystemMessage) msg).getContacts();
                List<String> filtered = contacts == null ? List.of() : contacts.stream()
                        .filter(u -> u != null && !u.isBlank() && !u.equals(currentUser))
                        .toList();
                contactList.setOnline(filtered);
                groupView.setContacts(filtered);
            }
            case TEXT -> {
                TextMessage text = (TextMessage) msg;
                if (!text.isGroup() && currentUser.equals(text.getReceiver())) {
                    contactList.remember(text.getSender());
                }
                chatView.appendIncomingMessage(text);
            }
            case IMAGE -> {
                ImageMessage image = (ImageMessage) msg;
                if (!image.isGroup() && currentUser.equals(image.getReceiver())) {
                    contactList.remember(image.getSender());
                }
                chatView.appendIncomingImage(image);
            }
            case GROUP_UPDATE -> {
                GroupMessage update = (GroupMessage) msg;
                if (update.getMembers() == null || update.getGroup() == null) {
                    return;
                }
                groupView.applyUpdate(update);
                if (!update.getMembers().contains(currentUser)) {
                    chatView.closeGroup(update.getGroup());
                }
            }
            case ERROR -> new Alert(Alert.AlertType.ERROR, ((SystemMessage) msg).getInfo()).show();
        }
    }

    private String resolveParam(String namedKey, String sysPropKey, String defaultValue) {
        String named = getParameters().getNamed().get(namedKey);
        if (named != null && !named.isBlank()) {
            return named;
        }
        String prop = System.getProperty(sysPropKey);
        return (prop != null && !prop.isBlank()) ? prop : defaultValue;
    }

    private static int parsePort(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    @Override
    public void stop() {
        connection.disconnect();
        chatView.shutdown();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
