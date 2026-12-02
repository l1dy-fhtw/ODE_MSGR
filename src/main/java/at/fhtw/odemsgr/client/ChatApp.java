package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.*;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;

public class ChatApp extends Application {
    private final ServerConnection connection = new ServerConnection();
    private final ListView<String> contactList = new ListView<>();
    private final TextArea chatArea = new TextArea();
    private String currentUser;

    @Override
    public void start(Stage stage) {
        // TODO [PP1 - F1]: Build simple Login box (username field + Connect button -> sends LOGIN SystemMessage)
        // TODO [PP1 - F2]: Build Chat box (contactList on left, chatArea + input field + Send button on right)
        // TODO [PP1 - F3]: When selecting a contact, call FileStorage.loadHistory(...) into chatArea

        BorderPane root = new BorderPane(chatArea, null, null, null, contactList);
        stage.setTitle("ODE_MSGR");
        stage.setScene(new Scene(root, 650, 420));
        stage.show();
    }

    private void handleIncoming(Message msg) {
        switch (msg.getType()) {
            case CONTACT_LIST -> contactList.getItems().setAll(((SystemMessage) msg).getContacts());
            case TEXT -> {
                TextMessage tm = (TextMessage) msg;
                chatArea.appendText(tm.formatForLog() + "\n");
                FileStorage.saveMessage(currentUser, tm.getSender(), tm);
            }
        }
    }

    public static void main(String[] args) {
        launch(args);
    }
}
