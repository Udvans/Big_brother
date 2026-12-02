package org.example.nkvd;


import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.image.Image;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

public class App extends Application {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String BLOCKLIST_FILE = "blocklist.txt";

    private final Watcher watcher = new Watcher();
    private final ObservableList<App.Row> events = FXCollections.observableArrayList();
    private final StringProperty status = new SimpleStringProperty("Остановлен");

    private final Properties settings = new Properties();
    private String passHash;

    private Stage stage;
    private Scene launcherScene;
    private Scene adminScene;
    private AnimatedToggleButton startStop;
    private Label statusBar;
    private TrayIcon trayIcon;

    // ================= модель строки таблицы =================
    public static class Row {
        private final StringProperty time = new SimpleStringProperty();
        private final StringProperty name = new SimpleStringProperty();
        private final StringProperty pid  = new SimpleStringProperty();
        private final StringProperty path = new SimpleStringProperty();
        private final StringProperty result = new SimpleStringProperty();

        public Row(String time, String name, String pid, String path, String result) {
            this.time.set(time);
            this.name.set(name);
            this.pid.set(pid);
            this.path.set(path);
            this.result.set(result);
        }

        public StringProperty timeProperty()   { return time; }
        public StringProperty nameProperty()   { return name; }
        public StringProperty pidProperty()    { return pid; }
        public StringProperty pathProperty()   { return path; }
        public StringProperty resultProperty() { return result; }
    }

    @Override
    public void start(Stage stage) {
        Platform.setImplicitExit(false);   // скрытие окна не завершает приложение
        this.stage = stage;
        Toolkit.getDefaultToolkit();       // пробуждаем AWT до JavaFX (для трея)
        loadSettings();

        try {
            watcher.loadList(BLOCKLIST_FILE);
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR,
                    "Не найден blocklist.txt: " + e.getMessage()).showAndWait();
        }
        watcher.addListener(this::onWatcherEvent);

        // иконка окна — из ресурсов, с защитой от отсутствия файла
        InputStream iconStream = getClass().getResourceAsStream("/icon.png");
        if (iconStream != null) {
            stage.getIcons().add(new Image(iconStream));
        } else {
            System.err.println("Иконка не найдена: src/main/resources/icon.png");
        }

        buildLauncher();
        buildAdmin();
        setupTray();

        stage.setTitle("Роскомнадзор");
        stage.setMinWidth(650);   // минимальные размеры для главного окна
        stage.setMinHeight(600);
        stage.setScene(launcherScene);
        launcherScene.getRoot().setStyle("-fx-background-color: white;");
        adminScene.getRoot().setStyle("-fx-background-color: white;");

        stage.show();

        stage.setOnCloseRequest(e -> {
            if (watcher.isRunning()) {
                e.consume();   // мониторинг активен — прячем в трей
                stage.hide();
            } else {
                watcher.stop();
                Platform.exit();
            }
        });
    }

    // ================= окно запуска =================
    private void buildLauncher() {
        Label title = new Label("Роскомнадзор");
        title.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");

        startStop = new AnimatedToggleButton(
                "/btn_before.png", "/btn_after.png", "/switch_on.mp4", "/switch_off.mp4");
        startStop.setVisualScale(0.4);
        startStop.setOnAction(e -> toggle());

        Label statusBarLauncher = new Label();
        statusBarLauncher.textProperty().bind(status);
        statusBarLauncher.setStyle("-fx-text-fill: #666;");

        Button adminBtn = new Button("Вход в админку");
        adminBtn.setPrefWidth(220);
        adminBtn.setOnAction(e -> requestAdmin());

        VBox box = new VBox(16, title, startStop, adminBtn, statusBarLauncher);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(40));
        launcherScene = new Scene(box, 380, 300);
    }

    // ================= админка =================
    private void buildAdmin() {
        TableView<Row> table = new TableView<>(events);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Пока ничего не заблокировано"));

        TableColumn<Row, String> cTime   = new TableColumn<>("Время");
        TableColumn<Row, String> cName   = new TableColumn<>("Процесс");
        TableColumn<Row, String> cPid    = new TableColumn<>("PID");
        TableColumn<Row, String> cPath   = new TableColumn<>("Путь");
        TableColumn<Row, String> cResult = new TableColumn<>("Результат");
        cTime.setCellValueFactory(new PropertyValueFactory<>("time"));
        cName.setCellValueFactory(new PropertyValueFactory<>("name"));
        cPid.setCellValueFactory(new PropertyValueFactory<>("pid"));
        cPath.setCellValueFactory(new PropertyValueFactory<>("path"));
        cResult.setCellValueFactory(new PropertyValueFactory<>("result"));
        cTime.setPrefWidth(90);
        cName.setPrefWidth(130);
        cPid.setPrefWidth(70);
        cResult.setPrefWidth(110);
        table.getColumns().setAll(List.of(cTime, cName, cPid, cPath, cResult));

        Button addProc = new Button("Добавить иноагента");
        addProc.setOnAction(e -> addProcessDialog());

        Button blockList = new Button("Список иноагентов");
        blockList.setOnAction(e -> blocklistDialog());

        Button clear = new Button("Очистить журнал");
        clear.setOnAction(e -> events.clear());

        Button changePass = new Button("Сменить пароль");
        changePass.setOnAction(e -> changePasswordDialog());

        Button logout = new Button("Выйти");
        logout.setOnAction(e -> {
            stage.setMinWidth(600);
            stage.setMinHeight(600);
            stage.setScene(launcherScene);
        });

        statusBar = new Label();
        statusBar.textProperty().bind(status);
        // цвет статуса зависит от состояния монитора
        status.addListener((obs, was, now) ->
                statusBar.setStyle(now.contains("активен")
                        ? "-fx-font-weight: bold; -fx-text-fill: #2a6f2a;"
                        : "-fx-font-weight: bold; -fx-text-fill: #a33;"));

        HBox controls = new HBox(12, addProc, blockList, clear, changePass, logout);
        controls.setPadding(new Insets(10));
        controls.setAlignment(Pos.CENTER_LEFT);

        BorderPane root = new BorderPane(table);
        root.setTop(controls);
        root.setBottom(statusBar);
        BorderPane.setMargin(statusBar, new Insets(6, 10, 6, 10));

        adminScene = new Scene(root, 900, 450);
        adminScene.getRoot().setStyle("-fx-background-color: white;");
    }

    private void showAdmin() {
        stage.setMinWidth(900);
        stage.setMinHeight(450);
        stage.setScene(adminScene);
        stage.show();
        stage.toFront();
    }

    // ---------- вход по паролю ----------
    private void requestAdmin() {
        Dialog<String> dlg = new Dialog<>();
        dlg.setTitle("Вход администратора");
        dlg.setHeaderText("Введите пароль администратора");

        PasswordField pf = new PasswordField();
        pf.setPromptText("пароль");
        dlg.getDialogPane().setContent(pf);

        ButtonType login = new ButtonType("Войти", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(login, ButtonType.CANCEL);
        dlg.setResultConverter(bt -> bt == login ? pf.getText() : null);

        Optional<String> res = dlg.showAndWait();
        res.ifPresent(pass -> {
            if (sha256(pass).equals(passHash)) {
                showAdmin();
            } else {
                new Alert(Alert.AlertType.ERROR, "Неверный пароль").showAndWait();
            }
        });
    }

    private void changePasswordDialog() {
        Dialog<String[]> dlg = new Dialog<>();
        dlg.setTitle("Смена пароля");
        dlg.setHeaderText("Введите старый и новый пароль");

        PasswordField old = new PasswordField();
        old.setPromptText("старый пароль");
        PasswordField nw = new PasswordField();
        nw.setPromptText("новый пароль");
        dlg.getDialogPane().setContent(new VBox(8, old, nw));

        ButtonType ok = new ButtonType("Сохранить", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        dlg.setResultConverter(bt -> bt == ok ? new String[]{old.getText(), nw.getText()} : null);

        Optional<String[]> res = dlg.showAndWait();
        res.ifPresent(pair -> {
            if (sha256(pair[0]).equals(passHash)) {
                if (pair[1].isEmpty()) {
                    new Alert(Alert.AlertType.WARNING, "Новый пароль пустой").showAndWait();
                } else {
                    passHash = sha256(pair[1]);
                    saveSettings();
                    new Alert(Alert.AlertType.INFORMATION, "Пароль изменён").showAndWait();
                }
            } else {
                new Alert(Alert.AlertType.ERROR, "Старый пароль неверен").showAndWait();
            }
        });
    }

    // ---------- добавление процесса ----------
    private void addProcessDialog() {
        List<Watcher.ProcInfo> all;
        try {
            all = watcher.listRunning();
        } catch (Exception ex) {
            new Alert(Alert.AlertType.ERROR,
                    "Не удалось получить список процессов: " + ex.getMessage()).showAndWait();
            return;
        }

        Dialog<Watcher.ProcInfo> dlg = new Dialog<>();
        dlg.setTitle("Добавление процесса");
        dlg.setHeaderText("Выберите запущенную программу");

        TextField filter = new TextField();
        filter.setPromptText("поиск по имени или пути");

        ListView<Watcher.ProcInfo> list = new ListView<>();
        list.setPrefSize(640, 380);
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Watcher.ProcInfo item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name() + " — " + item.path());
            }
        });

        Runnable applyFilter = () -> {
            String f = filter.getText().toLowerCase();
            list.getItems().setAll(all.stream()
                    .filter(p -> f.isEmpty()
                            || p.name().toLowerCase().contains(f)
                            || p.path().toLowerCase().contains(f))
                    .toList());
        };
        applyFilter.run();
        filter.textProperty().addListener((o, was, now) -> applyFilter.run());

        dlg.getDialogPane().setContent(new VBox(8, filter, list));
        ButtonType add = new ButtonType("Добавить", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(add, ButtonType.CANCEL);
        dlg.setResultConverter(bt -> bt == add ? list.getSelectionModel().getSelectedItem() : null);

        Optional<Watcher.ProcInfo> res = dlg.showAndWait();
        res.ifPresent(p -> {
            if (watcher.addToBlocklist(p.name())) {
                saveBlocklistQuietly();
                new Alert(Alert.AlertType.INFORMATION,
                        "В списке блокировки: " + p.name()).showAndWait();
            } else {
                new Alert(Alert.AlertType.INFORMATION, "Этот процесс уже в списке").showAndWait();
            }
        });
    }

    // ---------- просмотр и удаление из блок-листа ----------
    private void blocklistDialog() {
        Dialog<Void> dlg = new Dialog<>();
        dlg.setTitle("Список иноагентов");
        dlg.setHeaderText("Правила блокировки (файл blocklist.txt)");

        TextField filter = new TextField();
        filter.setPromptText("поиск");

        ListView<String> list = new ListView<>();
        list.setPrefSize(520, 360);

        Runnable applyFilter = () -> {
            String f = filter.getText().toLowerCase();
            list.getItems().setAll(watcher.getBlocklist().stream()
                    .filter(e -> f.isEmpty() || e.contains(f))
                    .toList());
        };
        applyFilter.run();
        filter.textProperty().addListener((o, was, now) -> applyFilter.run());

        Button removeBtn = new Button("Убрать выбранное");
        removeBtn.setDisable(true);
        list.getSelectionModel().selectedItemProperty().addListener((o, was, now) ->
                removeBtn.setDisable(now == null));
        removeBtn.setOnAction(e -> {
            String sel = list.getSelectionModel().getSelectedItem();
            if (sel == null) return;

            watcher.removeFromBlocklist(sel);
            if (saveBlocklistQuietly()) {
                applyFilter.run();
            }
        });

        ButtonType close = new ButtonType("Закрыть", ButtonType.CLOSE.getButtonData());
        dlg.getDialogPane().getButtonTypes().add(close);
        dlg.getDialogPane().setContent(new VBox(8, filter, list, removeBtn));

        dlg.showAndWait();
    }

    private boolean saveBlocklistQuietly() {
        try {
            watcher.saveList(BLOCKLIST_FILE);
            return true;
        } catch (Exception ex) {
            new Alert(Alert.AlertType.ERROR,
                    "Не удалось сохранить блок-лист: " + ex.getMessage()).showAndWait();
            return false;
        }
    }

    // ---------- запуск/остановка ----------
    private void toggle() {
        if (startStop.isSelected()) {
            try {
                watcher.start();
                status.set("Чебурнет включён");
            } catch (Exception ex) {
                startStop.setSelected(false);
                new Alert(Alert.AlertType.ERROR,
                        "Не удалось запустить мониторинг: " + ex.getMessage()).showAndWait();
            }
        } else {
            watcher.stop();
            status.set("Чебурнет остановлен");
        }
        startStop.animate(startStop.isSelected());
    }

    private void onWatcherEvent(String type, Watcher.Event ev) {
        Platform.runLater(() -> {
            if ("STOPPED".equals(type)) {
                startStop.setSelected(false);
                status.set("Чебурнет остановлен");
                return;
            }
            if (ev == null) return;
            events.add(new Row(ev.time().format(TS), ev.name(),
                    String.valueOf(ev.pid()), ev.path(),
                    ev.killed() ? "завершён" : "ОШИБКА прав"));
        });
    }

    // ================= трей =================
    private void setupTray() {
        if (!SystemTray.isSupported()) return;
        try {
            java.awt.Image img = Toolkit.getDefaultToolkit()
                    .createImage(getClass().getResource("/icon.png"));

            java.awt.PopupMenu menu = new java.awt.PopupMenu();

            java.awt.MenuItem adminItem = new java.awt.MenuItem("Админка…");
            adminItem.addActionListener(e -> Platform.runLater(() -> {
                stage.show();
                stage.toFront();
                requestAdmin();
            }));

            java.awt.MenuItem exitItem = new java.awt.MenuItem("Выход");
            exitItem.addActionListener(e -> Platform.runLater(() -> {
                watcher.stop();
                if (trayIcon != null) SystemTray.getSystemTray().remove(trayIcon);
                Platform.exit();
            }));

            menu.add(adminItem);
            menu.add(exitItem);

            trayIcon = new TrayIcon(img, "Роскомнадзор", menu);
            trayIcon.setImageAutoSize(true);
            SystemTray.getSystemTray().add(trayIcon);
        } catch (Exception e) {
            System.err.println("Трей недоступен: " + e.getMessage());
        }
    }

    // ================= пароль и настройки =================
    private void loadSettings() {
        try (InputStream is = new FileInputStream("settings.properties")) {
            settings.load(is);
        } catch (Exception ignored) { }
        passHash = settings.getProperty("admin.pass", sha256("0000"));
    }

    private void saveSettings() {
        settings.setProperty("admin.pass", passHash);
        try (OutputStream os = new FileOutputStream("settings.properties")) {
            settings.store(os, "РКН settings");
        } catch (Exception e) {
            System.err.println("Ошибка сохранения настроек: " + e.getMessage());
        }
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest(s.getBytes(StandardCharsets.UTF_8))) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void stop() {
        watcher.stop();
    }

    public static void main(String[] args) {
        launch(args);
    }
}