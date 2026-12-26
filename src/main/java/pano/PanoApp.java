package pano;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public class PanoApp extends Application {

    private MainController controleur;

    @Override
    public void start(Stage fenetre) {
        MainView vue = new MainView();
        controleur = new MainController(vue, new ImageService(), new PanoramaStitcher());

        Scene scene = new Scene(vue, 1100, 720);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        fenetre.setTitle("Pano Creator");
        fenetre.setMinWidth(720);
        fenetre.setMinHeight(520);
        fenetre.setScene(scene);
        // Fermer pendant l'enregistrement laisserait un fichier incomplet ou absent.
        fenetre.setOnCloseRequest(e -> {
            if (!controleur.peutFermer()) e.consume();
        });
        fenetre.show();
    }

    @Override
    public void stop() {
        controleur.arreter();
    }
}
