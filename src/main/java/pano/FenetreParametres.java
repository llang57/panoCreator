package pano;

import static pano.Langue.t;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Préférences du programme ; chaque choix s'applique aussitôt et reste pour la prochaine fois. */
class FenetreParametres extends Stage {

    final Map<Theme, RadioButton> themes = new EnumMap<>(Theme.class);
    final Map<Langue, RadioButton> langues = new EnumMap<>(Langue.class);
    /** Dans les deux langues : celui qui se trompe doit pouvoir revenir. */
    final Label redemarrage = discret("Le changement se fera au prochain démarrage du programme.\n"
            + "The change will take effect the next time you start the program.");
    final CheckBox aPropos = new CheckBox(t("Afficher « À propos » au démarrage"));
    final Button fermer = new Button(t("Fermer"));

    /**
     * @param carteGraphique case de la fenêtre principale, montrée ici
     * @param traduire       refait les fenêtres dans la langue choisie ; faux si un travail en cours l'empêche
     */
    FenetreParametres(Window parent, CheckBox carteGraphique, BooleanSupplier traduire) {
        initOwner(parent);
        setTitle(t("Paramètres"));
        ToggleGroup groupe = new ToggleGroup();
        HBox choix = new HBox(18);
        for (Theme t : Theme.values()) {
            RadioButton b = new RadioButton(t(t.libelle));
            b.setToggleGroup(groupe);
            b.setOnAction(e -> {
                Parametres.theme(t);
                Theme.appliquer(t);
            });
            themes.put(t, b);
            choix.getChildren().add(b);
        }
        ToggleGroup groupeLangues = new ToggleGroup();
        HBox choixLangue = new HBox(18);
        for (Langue l : Langue.values()) {
            RadioButton b = new RadioButton(t(l.libelle));
            b.setToggleGroup(groupeLangues);
            b.setOnAction(e -> {
                Parametres.langue(l);
                redemarrage.setVisible(l.enAnglais() != Langue.anglais() && !traduire.getAsBoolean());
                sizeToScene();
            });
            langues.put(l, b);
            choixLangue.getChildren().add(b);
        }
        redemarrage.setVisible(false);
        redemarrage.managedProperty().bind(redemarrage.visibleProperty());
        aPropos.setOnAction(e -> Parametres.aProposAuDemarrage(aPropos.isSelected()));
        Label vitesse = discret(t("Les calculs sont plus rapides. Décochez-la si l'aperçu s'affiche mal ou si le programme s'arrête."));
        fermer.setCancelButton(true);
        fermer.setOnAction(e -> hide());
        HBox bas = new HBox(fermer);
        bas.setAlignment(Pos.CENTER_RIGHT);

        VBox racine = new VBox(22, new VBox(10, titre(t("Langue") + (Langue.anglais() ? "" : " / Language")), choixLangue, redemarrage),
                new VBox(10, titre(t("Couleurs des fenêtres")), choix),
                new VBox(8, titre(t("Calculs")), carteGraphique, vitesse), new VBox(10, titre(t("Démarrage")), aPropos), bas);
        racine.getStyleClass().add("fenetre");
        racine.setPrefWidth(520);
        Scene scene = new Scene(racine);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setResizable(false);
    }

    /** Montre la fenêtre avec les choix en cours. */
    void ouvrir() {
        themes.get(Theme.choisi()).setSelected(true);
        langues.get(Parametres.langue()).setSelected(true);
        aPropos.setSelected(Parametres.aProposAuDemarrage());      // se change aussi dans « À propos »
        show();
        toFront();
    }

    private static Label titre(String t) {
        Label l = new Label(t);
        l.setStyle("-fx-font-weight: bold;");
        return l;
    }

    private static Label discret(String t) {
        Label l = new Label(t);
        l.getStyleClass().add("discret");
        l.setWrapText(true);
        return l;
    }
}
