package at.fhtw.odemsgr.client;

import at.fhtw.odemsgr.model.GroupMessage;
import at.fhtw.odemsgr.model.Message;
import at.fhtw.odemsgr.model.MessageType;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

public class GroupView extends VBox {
    private final Consumer<Message> onSend;
    private final Map<String, GroupMessage> groups = new TreeMap<>();
    private final ListView<String> groupList = new ListView<>();
    private final Label membersLabel = new Label();
    private final ListView<String> memberList = new ListView<>();
    private final ComboBox<String> contactBox = new ComboBox<>();
    private final Button addButton = new Button("Add");
    private final Button removeButton = new Button("Remove selected");
    private String currentUser;

    public GroupView(Consumer<Message> onSend) {
        this.onSend = onSend;

        Button newGroupButton = new Button("New group");
        newGroupButton.setMaxWidth(Double.MAX_VALUE);
        newGroupButton.setOnAction(e -> createGroup());
        groupList.getSelectionModel().selectedItemProperty().addListener((obs, oldVal, selected) -> showMembers());

        contactBox.setPromptText("Contact");
        contactBox.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(contactBox, Priority.ALWAYS);
        addButton.setOnAction(e -> sendRequest(MessageType.GROUP_ADD, contactBox.getValue()));
        removeButton.setMaxWidth(Double.MAX_VALUE);
        removeButton.setOnAction(e -> sendRequest(MessageType.GROUP_REMOVE, memberList.getSelectionModel().getSelectedItem()));

        setSpacing(6);
        setPadding(new Insets(8));
        setPrefWidth(200);
        getChildren().addAll(new Label("Groups"), groupList, newGroupButton,
                membersLabel, memberList, new HBox(6, contactBox, addButton), removeButton);
        showMembers();
    }

    public void onGroupSelected(Consumer<String> openGroup) {
        groupList.getSelectionModel().selectedItemProperty().addListener((obs, previous, selected) -> {
            if (selected != null) {
                openGroup.accept(selected);
            }
        });
    }

    public void clearSelection() {
        groupList.getSelectionModel().clearSelection();
    }

    public void setCurrentUser(String username) {
        currentUser = username;
        groups.clear();
        groupList.getItems().clear();
        setDisable(false);
        showMembers();
    }

    public void setContacts(List<String> contacts) {
        contactBox.getItems().setAll(contacts);
    }

    public void applyUpdate(GroupMessage update) {
        if (update.getMembers().contains(currentUser)) {
            groups.put(update.getGroup(), update);
        } else {
            groups.remove(update.getGroup());
        }
        String selected = groupList.getSelectionModel().getSelectedItem();
        // Replacing the list can select a different group at the old index.
        clearSelection();
        groupList.getItems().setAll(groups.keySet());
        if (selected != null && groups.containsKey(selected)) {
            groupList.getSelectionModel().select(selected);
        }
        showMembers();
    }

    private void showMembers() {
        String selected = groupList.getSelectionModel().getSelectedItem();
        GroupMessage group = selected == null ? null : groups.get(selected);
        boolean isAdmin = group != null && group.getAdmin().equals(currentUser);

        membersLabel.setText(group == null ? "Members" : "Members (admin: " + group.getAdmin() + ")");
        memberList.getItems().setAll(group == null ? List.of() : group.getMembers());
        contactBox.setDisable(!isAdmin);
        addButton.setDisable(!isAdmin);
        removeButton.setDisable(!isAdmin);
    }

    private void createGroup() {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle("New group");
        dialog.setHeaderText("Group name");
        dialog.showAndWait()
                .map(String::trim)
                .filter(name -> !name.isEmpty())
                .ifPresent(name -> onSend.accept(new GroupMessage(MessageType.GROUP_CREATE, currentUser, name, null)));
    }

    private void sendRequest(MessageType type, String member) {
        String group = groupList.getSelectionModel().getSelectedItem();
        if (group != null && member != null) {
            onSend.accept(new GroupMessage(type, currentUser, group, member));
        }
    }
}
