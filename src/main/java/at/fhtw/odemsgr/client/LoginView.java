package at.fhtw.odemsgr.client;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

import java.util.function.BiConsumer;

public class LoginView extends VBox {
    private final BiConsumer<String, String> onLogin;
    private final TextField usernameField = new TextField();
    private final PasswordField passwordField = new PasswordField();
    private final Button loginButton = new Button("Login");
    private final Label statusLabel = new Label();

    public LoginView(BiConsumer<String, String> onLogin) {
        this.onLogin = onLogin;

        Label titleLabel = new Label("ODE_MSGR");
        titleLabel.setStyle("-fx-font-size: 22px; -fx-font-weight: bold;");

        usernameField.setPromptText("Username");
        passwordField.setPromptText("Password");
        usernameField.setMaxWidth(240);
        passwordField.setMaxWidth(240);
        loginButton.setMaxWidth(240);
        loginButton.setDefaultButton(true);
        loginButton.setOnAction(e -> handleLogin());

        setSpacing(10);
        setPadding(new Insets(24));
        setAlignment(Pos.CENTER);
        getChildren().addAll(titleLabel, usernameField, passwordField, loginButton, statusLabel);
    }

    public void showError(String message) {
        statusLabel.setText(message);
        loginButton.setDisable(false);
    }

    public void showConnecting() {
        statusLabel.setText("Connecting...");
        loginButton.setDisable(true);
    }

    private void handleLogin() {
        String username = usernameField.getText().trim();
        String password = passwordField.getText();
        if (username.isEmpty() || password.isEmpty()) {
            showError("Username and password required");
            return;
        }
        showConnecting();
        onLogin.accept(username, password);
    }
}
