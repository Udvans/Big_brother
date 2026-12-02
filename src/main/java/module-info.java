module org.example.nkvd {
    requires javafx.controls;
    requires javafx.fxml;
    requires java.desktop;
    requires javafx.media;


    opens org.example.nkvd to javafx.fxml;
    exports org.example.nkvd;
}