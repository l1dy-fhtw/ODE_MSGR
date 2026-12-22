package at.fhtw.odemsgr.client;

import javafx.application.Platform;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Direct chats use raw usernames. Status labels belong only to the displayed cells. */
final class ContactList extends ListView<String> {
    private final Set<String> online = new LinkedHashSet<>();
    private final Set<String> known = new TreeSet<>();
    private String currentUser;

    ContactList() {
        setPrefWidth(200);
        setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                String status = online.contains(name) ? "Online · " : "Offline · ";
                setText(empty || name == null ? null : status + name);
            }
        });
    }

    void loadFor(String user) {
        currentUser = user;
        online.clear();
        known.clear();
        getItems().clear();
        Thread.ofPlatform().daemon().start(() -> {
            Set<String> partners = FileStorage.loadChatPartners(user);
            Platform.runLater(() -> {
                if (user.equals(currentUser) && known.addAll(partners)) {
                    updateContacts();
                }
            });
        });
    }

    void setOnline(List<String> users) {
        online.clear();
        online.addAll(users);
        updateContacts();
    }

    void remember(String name) {
        if (name == null || name.isBlank() || name.equals(currentUser)) {
            return;
        }
        if (known.add(name) && !online.contains(name)) {
            updateContacts();
        }
    }

    private void updateContacts() {
        String selected = getSelectionModel().getSelectedItem();
        Set<String> contacts = new LinkedHashSet<>(online);
        contacts.addAll(known);
        getSelectionModel().clearSelection();
        getItems().setAll(contacts);
        if (selected != null && contacts.contains(selected)) {
            getSelectionModel().select(selected);
        }
        refresh();
    }
}
