package pano;

import static pano.Langue.t;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Demande quel objectif a servi, quand les photos ne le disent pas ou se trompent. */
class FenetreObjectifs extends Stage {

    /**
     * Photos prises avec le même objectif.
     *
     * @param optique identifiant du groupe
     * @param lu      ce que disent les fichiers
     * @param choix   réponse précédente, ou null
     */
    record Groupe(String optique, String nom, IndiceObjectif lu, IndiceObjectif choix) {
    }

    /** Réponses proposées pour le type d'objectif. */
    enum Reponse {
        AUTO("Je ne sais pas"), CLASSIQUE("Objectif classique"), FISHEYE("Fisheye");

        private final String libelle;

        Reponse(String libelle) {
            this.libelle = libelle;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /** Tailles de capteur proposées, avec leur rapport au plein format. */
    enum Capteur {
        PLEIN("Plein format 24×36", 1), APSC("APS-C", 1.5), APSC_CANON("APS-C Canon", 1.6), MICRO43("Micro 4/3", 2);

        private final String libelle;
        private final double facteur;

        Capteur(String libelle, double facteur) {
            this.libelle = libelle;
            this.facteur = facteur;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    private static Capteur dernierCapteur = Capteur.PLEIN;

    /** Réponse pour un groupe de photos. */
    static class Ligne extends VBox {
        final Groupe groupe;
        final ComboBox<Reponse> reponse = new ComboBox<>();
        final TextField focale = new TextField();
        final ComboBox<Capteur> capteur = new ComboBox<>();

        Ligne(Groupe g) {
            super(6);
            groupe = g;
            Label nom = new Label(g.nom());
            nom.setWrapText(true);
            nom.setStyle("-fx-font-weight: bold;");
            Label lu = new Label(g.lu().focaleConnue()
                    ? t("D'après les fichiers : {0} mm en équivalent 24×36{1}.", Math.round(g.lu().equivalente()), g.lu().type() == null ? "" : ", fisheye")
                    : t("Les fichiers n'indiquent pas la focale{0}", (g.lu().type() == null ? "." : t(", mais il s'agit d'un fisheye."))));
            reponse.getItems().setAll(Reponse.values());
            capteur.getItems().setAll(Capteur.values());
            capteur.setValue(dernierCapteur);
            focale.setPrefColumnCount(5);
            focale.setPromptText(t("ex. 16"));
            IndiceObjectif connu = g.choix() != null ? g.choix() : g.lu();
            reponse.setValue(connu.type() == null ? Reponse.AUTO
                    : connu.type() == Objectif.Type.RECTILIGNE ? Reponse.CLASSIQUE : Reponse.FISHEYE);
            if (g.choix() != null && connu.focaleConnue()) {       // enregistrée en équivalent 24×36
                focale.setText("%.4g".formatted(connu.equivalente()).replaceAll("[.,]?0+$", ""));
                capteur.setValue(Capteur.PLEIN);
            }
            var inutile = reponse.valueProperty().isEqualTo(Reponse.AUTO);
            focale.disableProperty().bind(inutile);
            capteur.disableProperty().bind(inutile);
            Label titreFocale = new Label(t("Focale")), titreCapteur = new Label(t("Capteur"));
            titreFocale.setLabelFor(focale);
            titreCapteur.setLabelFor(capteur);
            HBox saisie = new HBox(8, reponse, titreFocale, focale, new Label("mm"), titreCapteur, capteur);
            for (var n : saisie.getChildren()) ((Region) n).setMinWidth(Region.USE_PREF_SIZE);
            saisie.setAlignment(Pos.CENTER_LEFT);
            getChildren().addAll(nom, lu, saisie);
        }

        /** Null si la réponse est « je ne sais pas ». La focale est facultative. */
        IndiceObjectif lire() throws NumberFormatException {
            if (reponse.getValue() == Reponse.AUTO) return null;
            String texte = focale.getText().toLowerCase(Locale.ROOT).replace("mm", "").replace(',', '.').strip();
            double mm = texte.isEmpty() ? 0 : Double.parseDouble(texte);
            if (!texte.isEmpty() && !(mm >= 1 && mm <= 2000)) throw new NumberFormatException();
            return IndiceObjectif.choisi(reponse.getValue() == Reponse.FISHEYE ? Objectif.Type.EQUISOLIDE : Objectif.Type.RECTILIGNE,
                    mm * capteur.getValue().facteur);
        }
    }

    final List<Ligne> lignes = new ArrayList<>();
    final Button valider = new Button(t("Valider"));
    private final Label erreur = new Label();

    /**
     * @param question vrai si la fenêtre s'ouvre d'elle-même, faute de renseignements dans les fichiers
     * @param reponses reçoit la réponse de chaque groupe ; null pour « je ne sais pas »
     */
    FenetreObjectifs(Window parent, List<Groupe> groupes, boolean question, Consumer<Map<String, IndiceObjectif>> reponses) {
        initOwner(parent);
        setTitle(t("Objectif des photos"));
        Label intro = new Label(question
                ? t("Certaines photos ne disent pas avec quel objectif elles ont été prises. Si vous le savez, "
                + "indiquez-le : l'assemblage sera plus sûr. Sinon, passez : le programme cherche déjà par lui-même.")
                : t("Le programme reconnaît l'objectif tout seul. Corrigez-le ici si le résultat est déformé."));
        intro.setWrapText(true);
        Label astuce = new Label(t("Un fisheye courbe fortement les lignes droites. La focale est écrite sur l'objectif ; laissez la "
                + "case vide si vous ne la connaissez pas."));
        astuce.setWrapText(true);
        VBox liste = new VBox(18);
        for (Groupe g : groupes) lignes.add(new Ligne(g));
        liste.getChildren().setAll(lignes);
        ScrollPane defilement = new ScrollPane(liste);
        defilement.setFitToWidth(true);
        defilement.getStyleClass().add("bande");
        defilement.setPrefViewportHeight(Math.min(3, lignes.size()) * 118);
        VBox.setVgrow(defilement, Priority.ALWAYS);

        erreur.getStyleClass().add("erreur");
        HBox.setHgrow(erreur, Priority.ALWAYS);
        erreur.setMaxWidth(Double.MAX_VALUE);
        Button passer = new Button(question ? t("Passer") : t("Annuler|renoncer"));
        passer.setCancelButton(true);
        passer.setOnAction(e -> hide());
        valider.setDefaultButton(true);
        valider.setOnAction(e -> {
            Map<String, IndiceObjectif> lues = new HashMap<>();
            for (Ligne ligne : lignes)
                try {
                    lues.put(ligne.groupe.optique(), ligne.lire());
                    if (!ligne.capteur.isDisabled()) dernierCapteur = ligne.capteur.getValue();
                } catch (NumberFormatException x) {
                    erreur.setText(t("Indiquez la focale en millimètres, par exemple 16."));
                    ligne.focale.requestFocus();
                    return;
                }
            hide();
            reponses.accept(lues);
        });
        HBox bas = new HBox(12, erreur, passer, valider);
        bas.setAlignment(Pos.CENTER_RIGHT);
        VBox racine = new VBox(14, intro, astuce, defilement, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 660, Region.USE_COMPUTED_SIZE);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
    }
}
