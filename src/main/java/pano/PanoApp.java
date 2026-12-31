package pano;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.List;

/** Ouvre la fenêtre principale, et la refait quand la langue change. */
public class PanoApp extends Application {

    private Stage fenetre;
    private MainController controleur;
    private FenetreAide aide;
    private Alert aPropos;

    @Override
    public void start(Stage fenetre) {
        this.fenetre = fenetre;
        Icone.poserPartout();
        Theme.appliquer(Parametres.theme());
        Langue.appliquer(Parametres.langue());
        MainView vue = preparer();

        Scene scene = new Scene(vue, 1100, 720);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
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

    private MainView preparer() {
        MainView vue = new MainView();
        controleur = new MainController(vue, new ImageService(), new PanoramaStitcher());
        controleur.traduire = () -> {
            Platform.runLater(this::traduire);          // la fenêtre des paramètres, qui le demande, va se fermer
            return true;
        };
        vue.aide.setOnAction(e -> {
            if (aide == null) aide = new FenetreAide(fenetre, getHostServices()::showDocument);
            aide.ouvrir();
        });
        vue.aPropos.setOnAction(e -> {
            if (aPropos == null || !aPropos.isShowing()) aPropos = APropos.creer(fenetre, getHostServices()::showDocument);
            aPropos.show();
        });
        fenetre.titleProperty().bind(controleur.nomProjet.map(nom -> nom.isEmpty() ? "Pano Creator" : nom + " - Pano Creator"));
        return vue;
    }

    /** Les textes sont posés à la création : on refait tout, puisqu'aucune photo n'est ouverte. */
    private void traduire() {
        Langue.appliquer(Parametres.langue());
        for (Window w : List.copyOf(Window.getWindows())) if (w != fenetre) w.hide();
        aide = null;
        controleur.arreter();
        MainView vue = preparer();
        fenetre.getScene().setRoot(vue);
        vue.parametres.fire();
    }

    @Override
    public void stop() {
        controleur.arreter();
    }
}
