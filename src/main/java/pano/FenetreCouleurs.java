package pano;

import static pano.Langue.t;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.List;

/** Réglage des couleurs ; l'aperçu de la fenêtre principale suit les curseurs. */
class FenetreCouleurs extends Stage {

    final Slider luminosite = curseur(), contraste = curseur(), chaleur = curseur(), saturation = curseur();
    final Button neutre = new Button(t("Réinitialiser")), fermer = new Button(t("Fermer"));
    private final Runnable modifie;
    private boolean silencieux;

    /** @param modifie appelé à chaque mouvement d'un curseur, et quand il est relâché */
    FenetreCouleurs(Window parent, Runnable modifie) {
        this.modifie = modifie;
        initOwner(parent);
        setTitle(t("Couleurs"));
        GridPane grille = new GridPane(12, 14);
        ligne(grille, 0, t("Luminosité"), luminosite, t("plus sombre"), t("plus clair"));
        ligne(grille, 1, t("Contraste"), contraste, t("plus doux"), t("plus marqué"));
        ligne(grille, 2, t("Chaleur"), chaleur, t("plus bleu"), t("plus doré"));
        ligne(grille, 3, t("Saturation"), saturation, t("noir et blanc"), t("couleurs vives"));

        neutre.setOnAction(e -> {
            regler(Couleurs.NEUTRE);
            modifie.run();
        });
        neutre.disableProperty().bind(luminosite.valueProperty().isEqualTo(0).and(contraste.valueProperty().isEqualTo(0))
                .and(chaleur.valueProperty().isEqualTo(0)).and(saturation.valueProperty().isEqualTo(0)));
        fermer.setCancelButton(true);
        fermer.setOnAction(e -> hide());
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        HBox bas = new HBox(10, neutre, ressort, fermer);
        bas.setAlignment(Pos.CENTER_LEFT);
        VBox racine = new VBox(18, grille, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setResizable(false);
    }

    private static Slider curseur() {
        Slider s = new Slider(-100, 100, 0);
        s.setBlockIncrement(5);
        s.setPrefWidth(260);
        return s;
    }

    private void ligne(GridPane grille, int rang, String nom, Slider s, String moins, String plus) {
        Label titre = new Label(t("{0} :", nom)), gauche = new Label(moins), droite = new Label(plus);
        titre.setLabelFor(s);
        s.setAccessibleText(nom);
        s.setTooltip(new Tooltip(t("Double-cliquez pour revenir au milieu")));
        for (Label l : List.of(gauche, droite)) l.getStyleClass().add("discret");
        GridPane.setHalignment(gauche, javafx.geometry.HPos.RIGHT);
        grille.addRow(rang, titre, gauche, s, droite);
        s.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) s.setValue(0);
        });
        s.valueProperty().addListener((o, avant, apres) -> prevenir());
        s.valueChangingProperty().addListener((o, avant, apres) -> prevenir());
    }

    private void prevenir() {
        if (!silencieux) modifie.run();
    }

    /** Vrai tant qu'un curseur est tenu : l'historique attend qu'il soit lâché. */
    boolean enMouvement() {
        return luminosite.isValueChanging() || contraste.isValueChanging() || chaleur.isValueChanging() || saturation.isValueChanging();
    }

    /** Couleurs réglées par les curseurs. */
    Couleurs lire() {
        return new Couleurs(part(luminosite), part(contraste), part(chaleur), part(saturation));
    }

    private static double part(Slider s) {
        return Math.round(s.getValue()) / 100.0;
    }

    /** Place les curseurs sans appeler {@code modifie}. */
    void regler(Couleurs c) {
        silencieux = true;
        luminosite.setValue(100 * c.luminosite());
        contraste.setValue(100 * c.contraste());
        chaleur.setValue(100 * c.chaleur());
        saturation.setValue(100 * c.saturation());
        silencieux = false;
    }
}
