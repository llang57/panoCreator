package pano;

import javafx.application.Application;

/** Point d'entrée distinct d'Application : requis pour lancer JavaFX depuis le classpath. */
public class Launcher {
    public static void main(String[] args) {
        Application.launch(PanoApp.class, args);
    }
}
