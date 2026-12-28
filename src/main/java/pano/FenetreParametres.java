package pano;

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

/** Préférences du programme ; chaque choix s'applique aussitôt et reste pour la prochaine fois. */
class FenetreParametres extends Stage {

    final Map<Theme, RadioButton> themes = new EnumMap<>(Theme.class);
    final CheckBox aPropos = new CheckBox("Afficher « À propos » au démarrage");
    final Button fermer = new Button("Fermer");

    /** @param carteGraphique case de la fenêtre principale, montrée ici */
    FenetreParametres(Window parent, CheckBox carteGraphique) {
        initOwner(parent);
        setTitle("Paramètres");
        ToggleGroup groupe = new ToggleGroup();
        HBox choix = new HBox(18);
        for (Theme t : Theme.values()) {
            RadioButton b = new RadioButton(t.libelle);
            b.setToggleGroup(groupe);
            b.setOnAction(e -> {
                Parametres.theme(t);
                Theme.appliquer(t);
            });
            themes.put(t, b);
            choix.getChildren().add(b);
        }
        aPropos.setOnAction(e -> Parametres.aProposAuDemarrage(aPropos.isSelected()));
        Label vitesse = discret("Les calculs sont plus rapides. Décochez-la si l'aperçu s'affiche mal ou si le programme s'arrête.");
        fermer.setCancelButton(true);
        fermer.setOnAction(e -> hide());
        HBox bas = new HBox(fermer);
        bas.setAlignment(Pos.CENTER_RIGHT);

        VBox racine = new VBox(22, new VBox(10, titre("Couleurs des fenêtres"), choix),
                new VBox(8, titre("Calculs"), carteGraphique, vitesse), new VBox(10, titre("Démarrage"), aPropos), bas);
        racine.getStyleClass().add("fenetre");
        racine.setPrefWidth(520);
        Scene scene = new Scene(racine);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setResizable(false);
    }

    void ouvrir() {
        themes.get(Theme.choisi()).setSelected(true);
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
