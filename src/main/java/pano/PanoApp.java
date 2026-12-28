package pano;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.stage.Stage;

public class PanoApp extends Application {

    private MainController controleur;
    private FenetreAide aide;
    private Alert aPropos;

    @Override
    public void start(Stage fenetre) {
        Icone.poserPartout();
        Theme.appliquer(Parametres.theme());
        MainView vue = new MainView();
        controleur = new MainController(vue, new ImageService(), new PanoramaStitcher());

        Scene scene = new Scene(vue, 1100, 720);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        vue.aide.setOnAction(e -> {
            if (aide == null) aide = new FenetreAide(fenetre, getHostServices()::showDocument);
            aide.ouvrir();
        });
        vue.aPropos.setOnAction(e -> {
            if (aPropos == null || !aPropos.isShowing()) aPropos = APropos.creer(fenetre, getHostServices()::showDocument);
            aPropos.show();
        });
        fenetre.titleProperty().bind(controleur.nomProjet.map(nom -> nom.isEmpty() ? "Pano Creator" : nom + " - Pano Creator"));
        fenetre.setMinWidth(1020);
        fenetre.setMinHeight(620);
        fenetre.setScene(scene);
        fenetre.setMaximized(true);         // la taille de la scène sert quand on réduit la fenêtre
        // Fermer pendant l'enregistrement laisserait un fichier incomplet ou absent ; et un travail à la main se conserve.
        fenetre.setOnCloseRequest(e -> {
            if (!controleur.peutFermer()) e.consume();
        });
        fenetre.show();
        if (Parametres.aProposAuDemarrage()) vue.aPropos.fire();
    }

    @Override
    public void stop() {
        controleur.arreter();
    }
}
