package pano;

import javafx.application.Application;

/** Point d'entrée distinct d'Application : requis pour lancer JavaFX depuis le classpath. */
public class Launcher {
    /** Lance le programme ; avec {@code --verifier}, contrôle seulement les bibliothèques natives. */
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("--verifier")) {      // contrôle de l'exécutable après sa construction
            BibliothequesNatives.verifier();
            return;
        }
        Application.launch(PanoApp.class, args);
    }
}
