package org.example.nkvd;

import javafx.scene.control.ToggleButton;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;

import java.util.Objects;

public class AnimatedToggleButton extends ToggleButton {

    private final ImageView beforeView = new ImageView();
    private final ImageView afterView  = new ImageView();
    private final MediaView mediaView  = new MediaView();

    private final String videoOn;
    private final String videoOff;

    private MediaPlayer player;
    private boolean animating = false;

    public AnimatedToggleButton(String imgBefore, String imgAfter, String videoOn, String videoOff) {
        this.videoOn = videoOn;
        this.videoOff = videoOff;

        beforeView.setImage(loadImage(imgBefore));
        afterView.setImage(loadImage(imgAfter));
        afterView.setOpacity(0);          // «после» невидима, пока не сыграли ролик
        mediaView.setVisible(false);

        // mediaView — ВЕРХНИЙ слой: иначе ролик «выкл» прячется под картинкой «после»
        StackPane layers = new StackPane(beforeView, afterView, mediaView);
        setGraphic(layers);
        setText("");
        setStyle("-fx-background-color: transparent; -fx-padding: 0;");
    }

    /** Масштабирует кнопку: 0.5 = в два раза меньше оригинала картинок. */
    public void setVisualScale(double scale) {
        double w = beforeView.getImage().getWidth() * scale;
        double h = beforeView.getImage().getHeight() * scale;
        setPrefSize(w, h);
        beforeView.setFitWidth(w);
        beforeView.setFitHeight(h);
        afterView.setFitWidth(w);
        afterView.setFitHeight(h);
        mediaView.setFitWidth(w);
        mediaView.setFitHeight(h);
    }

    /** Проигрывает переход: on = включение, off = выключение. */
    public void animate(boolean on) {
        // прерываем текущую анимацию, если идёт
        if (player != null) {
            player.setOnEndOfMedia(null);
            player.dispose();
            player = null;
        }
        mediaView.setVisible(false);
        animating = true;
        // картинки НЕ трогаем: до конца ролика снизу лежит исходное состояние

        MediaPlayer p;
        try {
            p = new MediaPlayer(loadMedia(on ? videoOn : videoOff));
        } catch (RuntimeException e) {
            animating = false;
            System.err.println("Не удалось загрузить видео: " + e.getMessage());
            return;
        }

        p.setMute(true);
        p.setOnError(() -> animating = false);
        p.setOnEndOfMedia(() -> {
            // финальную картинку ставим только здесь
            beforeView.setOpacity(on ? 0 : 1);
            afterView.setOpacity(on ? 1 : 0);
            mediaView.setVisible(false);
            animating = false;
        });
        player = p;

        mediaView.setMediaPlayer(p);
        p.setOnReady(() -> mediaView.setVisible(true));
        p.play();
    }


    private Image loadImage(String path) {
        return new Image(Objects.requireNonNull(
                getClass().getResourceAsStream(path), "Ресурс не найден: " + path));
    }

    private Media loadMedia(String path) {
        return new Media(Objects.requireNonNull(
                getClass().getResource(path), "Ресурс не найден: " + path).toExternalForm());
    }
}