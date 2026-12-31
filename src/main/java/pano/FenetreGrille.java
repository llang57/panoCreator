package pano;

import static pano.Langue.t;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.function.Consumer;

/** Demande combien de photos ont été prises en largeur et en hauteur, quand elles forment une grille régulière. */
class FenetreGrille extends Stage {

    final Spinner<Integer> colonnes, rangees;
    final ComboBox<Grille.Parcours> parcours = new ComboBox<>();
    final Button valider = new Button(t("Valider")), automatique = new Button(t("Laisser le programme chercher"));
    final Label resume = new Label();
    private final int total;

    /**
     * @param total   nombre de photos de la série
     * @param depart  grille déjà indiquée, ou reconnue ; null si on ne sait rien
     * @param reponse reçoit la grille ; null pour laisser le programme la reconnaître
     */
    FenetreGrille(Window parent, int total, Grille depart, boolean indiquee, Consumer<Grille> reponse) {
        this.total = total;
        initOwner(parent);
        initModality(Modality.WINDOW_MODAL);
        setTitle(t("Photos prises en grille"));
        Grille g = depart != null ? depart : proposer(total);
        colonnes = nombre(g.colonnes(), t("Photos en largeur"));
        rangees = nombre(g.rangees(), t("Photos en hauteur"));
        parcours.getItems().setAll(Grille.Parcours.values());
        parcours.setValue(indiquee ? g.parcours() : Grille.Parcours.AUTO);

        Label intro = new Label(t("Si vous avez pris vos photos en lignes et en colonnes régulières, indiquez combien. L'assemblage est plus rapide et plus sûr, "
                + "et les photos de ciel, qui n'ont aucun détail, trouvent leur place."));
        intro.setWrapText(true);
        GridPane champs = new GridPane(12, 10);
        champs.addRow(0, nom(t("Photos en largeur"), colonnes), colonnes);
        champs.addRow(1, nom(t("Photos en hauteur"), rangees), rangees);
        champs.addRow(2, nom(t("Ordre des photos"), parcours), parcours);
        Label astuce = new Label(t("Les photos doivent être dans l'ordre où elles ont été prises. Le coin de départ est reconnu tout seul."));
        astuce.setWrapText(true);
        resume.setWrapText(true);
        colonnes.valueProperty().addListener((o, avant, c) -> accorder(c, rangees));
        rangees.valueProperty().addListener((o, avant, r) -> accorder(r, colonnes));
        parcours.valueProperty().addListener((o, avant, p) -> resumer());
        resumer();

        automatique.setDisable(!indiquee);
        automatique.setOnAction(e -> {
            hide();
            reponse.accept(null);
        });
        Button annuler = new Button(t("Annuler|renoncer"));
        annuler.setCancelButton(true);
        annuler.setOnAction(e -> hide());
        valider.setDefaultButton(true);
        valider.setOnAction(e -> {
            hide();
            reponse.accept(lire());
        });
        HBox bas = new HBox(12, automatique, annuler, valider);
        bas.setAlignment(Pos.CENTER_RIGHT);
        VBox racine = new VBox(14, intro, champs, resume, astuce, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 560, Region.USE_COMPUTED_SIZE);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
    }

    /** Grille affichée. */
    Grille lire() {
        return new Grille(colonnes.getValue(), rangees.getValue(), parcours.getValue());
    }

    /** La grille la moins allongée, plus large que haute : la plus probable. */
    static Grille proposer(int total) {
        int rangees = 1;
        for (int r = 2; r * r <= total; r++) if (total % r == 0) rangees = r;
        return new Grille(Math.max(1, total / rangees), rangees, Grille.Parcours.AUTO);
    }

    /** L'autre nombre suit, si le compte peut tomber juste. */
    private void accorder(int voulu, Spinner<Integer> autre) {
        if (total % voulu == 0 && !lire().convient(total)) autre.getValueFactory().setValue(total / voulu);
        resumer();
    }

    private void resumer() {
        Grille g = lire();
        int cases = g.colonnes() * g.rangees();
        boolean convient = g.convient(total);
        valider.setDisable(!convient);
        resume.getStyleClass().remove("erreur");
        if (!convient) resume.getStyleClass().add("erreur");
        resume.setText(!convient ? t("{0} × {1} = {2}, mais il y a {3} photos.", g.colonnes(), g.rangees(), cases, total)
                : total == cases ? t("{0} × {1} = {2} : le compte est bon.", g.colonnes(), g.rangees(), cases)
                : total < cases ? t("La dernière ligne est incomplète : il y a {0} photos pour {1} places.", total, cases)
                : t("{0} photos à chaque place, en expositions différentes.", total / cases));
    }

    private static Spinner<Integer> nombre(int valeur, String role) {
        Spinner<Integer> s = new Spinner<>(1, RenduSpherique.PHOTOS_MAX, valeur);
        s.setEditable(true);
        s.setPrefWidth(110);
        s.getEditor().setAccessibleText(role);
        // Une saisie illisible garde la valeur précédente.
        var convertir = s.getValueFactory().getConverter();
        s.getValueFactory().setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Integer v) {
                return convertir.toString(v);
            }

            @Override
            public Integer fromString(String texte) {
                String chiffres = texte.strip();
                return chiffres.matches("\\d{1,4}") ? Math.clamp(Integer.parseInt(chiffres), 1, RenduSpherique.PHOTOS_MAX) : s.getValue();
            }
        });
        s.getEditor().textProperty().addListener((o, avant, texte) -> {
            if (texte.matches("[1-9]\\d{0,3}")) s.commitValue();
        });
        return s;
    }

    private static Label nom(String texte, javafx.scene.Node cible) {
        Label l = new Label(texte);
        l.setLabelFor(cible);
        return l;
    }
}
