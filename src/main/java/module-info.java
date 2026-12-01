module at.fhtw.odemsgr {
    requires javafx.controls;
    requires javafx.fxml;

    opens at.fhtw.odemsgr.client to javafx.fxml;
    exports at.fhtw.odemsgr.client;
    exports at.fhtw.odemsgr.server;
    exports at.fhtw.odemsgr.model;
}