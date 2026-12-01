package at.fhtw.odemsgr.client;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

public class ChatApp extends Application {
    @Override
    public void start(Stage stage) {
        Label label = new Label("ODE_MSGR – JavaFX Setup Ready");
        stage.setTitle("ODE_MSGR");
        stage.setScene(new Scene(new StackPane(label), 500, 350));
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }
}