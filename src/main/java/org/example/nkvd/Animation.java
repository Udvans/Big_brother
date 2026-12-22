package org.example.nkvd;

import java.util.Objects;

import javafx.scene.control.ToggleButton;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;

public class Animation extends ToggleButton {

    private final ImageView beforeView = new ImageView();
    private final ImageView afterView  = new ImageView();
    private final MediaView mediaView  = new MediaView();

    private final String videoOn;
    private final String videoOff;

    private MediaPlayer player;
    private boolean animating = false;

    public Animation(String imgBefore, String imgAfter, String videoOn, String videoOff) {
        this.videoOn = videoOn;
        this.videoOff = videoOff;

        beforeView.setImage(loadImage(imgBefore));
        afterView.setImage(loadImage(imgAfter));
        afterView.setOpacity(0);
        mediaView.setVisible(false);

        StackPane layers = new StackPane(beforeView, afterView, mediaView);
        setGraphic(layers);
        setText("");
        setStyle("-fx-background-color: transparent; -fx-padding: 0;");
    }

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

    /** Проигрывает анимацию кнопки */
    public void animate(boolean on) {
        if (player != null) {
            player.setOnEndOfMedia(null);
            player.dispose();
            player = null;
        }
        mediaView.setVisible(false);
        animating = true;

        MediaPlayer p;
        try {
            p = new MediaPlayer(loadMedia(on ? videoOn : videoOff));
        } catch (RuntimeException e) {
            animating = false;
            System.err.println("Не удалось загрузить: " + e.getMessage());
            return;
        }

        p.setMute(true);
        p.setOnError(() -> animating = false);
        p.setOnEndOfMedia(() -> {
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