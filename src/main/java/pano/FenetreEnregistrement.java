package pano;

import static pano.Langue.t;

import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.function.Consumer;

/** Réglages du fichier à enregistrer : limites de l'image, format, compression et taille. */
class FenetreEnregistrement extends Stage {

    final VueCadre cadre;
    final ComboBox<Enregistrement.Format> format = new ComboBox<>();
    final Slider qualite = new Slider(50, 100, 95);
    final ComboBox<Enregistrement.Compression> compression = new ComboBox<>();
    final CheckBox seizeBits = new CheckBox(t("16 bits par couleur")), informations = new CheckBox(t("Garder la date, l'appareil et le lieu des photos"));
    final ComboBox<Enregistrement.Taille> taille = new ComboBox<>();
    final TextField largeur = new TextField();
    final Button valider = new Button(t("Choisir le nom et enregistrer…"));
    final Label resume = new Label();
    /** Part retirée de chaque côté, en pourcentage. */
    final Spinner<Double> gauche = marge(t("Couper à gauche")), haut = marge(t("Couper en haut")),
            droite = marge(t("Couper à droite")), bas = marge(t("Couper en bas"));
    private final int[] pleine, detail;
    private final Label avis = new Label();
    private boolean synchronise;

    /**
     * @param pleine taille réelle de l'image entière, en pixels
     * @param detail la même en gardant tous les détails des photos ; cette taille n'est proposée que si elle est plus grande
     * @param fine   vrai si l'image peut être enregistrée en 16 bits par couleur
     * @param vue360 vrai si l'image est destinée aux visionneuses 360°
     */
    FenetreEnregistrement(Window parent, Image apercu, int[] pleine, int[] detail, boolean fine, boolean vue360, Enregistrement depart,
                          Consumer<Enregistrement> suite) {
        this.pleine = pleine;
        this.detail = detail;
        initOwner(parent);
        initModality(Modality.WINDOW_MODAL);
        setTitle(t("Enregistrer le panorama"));
        cadre = new VueCadre(apercu);
        cadre.getStyleClass().add("apercu");
        cadre.setPrefSize(560, 420);
        HBox.setHgrow(cadre, Priority.ALWAYS);

        format.getItems().setAll(Enregistrement.Format.values());
        format.setValue(depart.format());
        compression.getItems().setAll(Enregistrement.Compression.values());
        compression.setValue(depart.compression());
        qualite.setValue(depart.qualite());
        qualite.setBlockIncrement(5);
        seizeBits.setSelected(depart.seizeBits());
        informations.setSelected(depart.informations());
        informations.setTooltip(new Tooltip(t("Décochez avant de partager une image prise chez vous : le lieu peut y figurer.")));
        taille.getItems().setAll(Enregistrement.Taille.values());
        if (detail[0] < 1.02 * pleine[0]) taille.getItems().remove(Enregistrement.Taille.DETAILS);
        taille.setValue(taille.getItems().contains(depart.taille()) ? depart.taille() : Enregistrement.Taille.REELLE);
        largeur.setPrefColumnCount(6);
        if (depart.largeur() > 0) largeur.setText(String.valueOf(depart.largeur()));

        var jpeg = format.valueProperty().isEqualTo(Enregistrement.Format.JPEG);
        Label valeur = new Label();
        valeur.setMinWidth(30);
        valeur.textProperty().bind(Bindings.format("%.0f", qualite.valueProperty()));
        HBox.setHgrow(qualite, Priority.ALWAYS);
        HBox ligneQualite = new HBox(8, qualite, valeur);
        VBox choixQualite = champ(t("Qualité (plus basse : fichier plus petit)"), qualite, ligneQualite);
        VBox choixCompression = champ(t("Compression, sans perte de qualité"), compression, compression);
        montrerSi(choixQualite, jpeg);
        montrerSi(choixCompression, jpeg.not());
        montrerSi(seizeBits, jpeg.not().and(Bindings.createBooleanBinding(() -> fine)));
        Label unite = new Label(t("pixels de large"));
        HBox ligneLargeur = new HBox(8, largeur, unite);
        largeur.setAccessibleText(t("Largeur en pixels"));
        ligneLargeur.setAlignment(Pos.CENTER_LEFT);
        montrerSi(ligneLargeur, taille.valueProperty().isEqualTo(Enregistrement.Taille.LIBRE));
        for (ComboBox<?> c : new ComboBox<?>[]{format, compression, taille}) c.setMaxWidth(Double.MAX_VALUE);

        GridPane marges = new GridPane(8, 6);
        marges.addRow(0, nom(t("Gauche"), gauche), gauche, nom(t("Droite"), droite), droite);
        marges.addRow(1, nom(t("Haut"), haut), haut, nom(t("Bas"), bas), bas);
        Button entiere = new Button(t("Garder toute l'image"));
        entiere.setOnAction(e -> cadre.limites.set(Enregistrement.Limites.ENTIERES));
        entiere.disableProperty().bind(cadre.limites.isEqualTo(Enregistrement.Limites.ENTIERES));
        Label titreMarges = new Label(t("Couper les bords, en % de l'image"));
        titreMarges.setStyle("-fx-font-weight: bold;");

        resume.setWrapText(true);
        avis.setWrapText(true);
        avis.setText(t("Pour une visionneuse 360°, choisissez JPEG."));
        montrerSi(avis, jpeg.not().and(Bindings.createBooleanBinding(() -> vue360)));
        VBox options = new VBox(12, champ(t("Type de fichier"), format, format), choixQualite, choixCompression, seizeBits, informations,
                champ(t("Taille de l'image"), taille, taille), ligneLargeur, new VBox(6, titreMarges, marges, entiere), resume, avis);
        options.setPrefWidth(330);
        options.setMinWidth(330);
        Label astuce = new Label(t("Tirez les bords du cadre pour choisir ce qui sera enregistré."));
        VBox.setVgrow(cadre, Priority.ALWAYS);
        VBox image = new VBox(8, astuce, cadre);
        HBox.setHgrow(image, Priority.ALWAYS);
        HBox corps = new HBox(18, image, options);
        VBox.setVgrow(corps, Priority.ALWAYS);

        Button annuler = new Button(t("Annuler|renoncer"));
        annuler.setCancelButton(true);
        annuler.setOnAction(e -> hide());
        valider.getStyleClass().add("principal");
        valider.setDefaultButton(true);
        valider.setOnAction(e -> {
            Enregistrement choix = lire();
            if (choix == null) {
                largeur.requestFocus();
                return;
            }
            hide();
            suite.accept(choix);
        });
        HBox actions = new HBox(12, annuler, valider);
        actions.setAlignment(Pos.CENTER_RIGHT);

        cadre.limites.addListener((o, avant, l) -> limitesModifiees(l));
        for (Spinner<Double> s : java.util.List.of(gauche, haut, droite, bas))
            s.valueProperty().addListener((o, avant, apres) -> margesModifiees());
        taille.valueProperty().addListener((o, avant, apres) -> {
            if (apres == Enregistrement.Taille.LIBRE && largeur.getText().isBlank())
                largeur.setText(String.valueOf(cadre.limites.get().dans(pleine[0], pleine[1]).width()));
            resumer();
        });
        largeur.textProperty().addListener((o, avant, apres) -> resumer());
        format.valueProperty().addListener((o, avant, apres) -> resumer());
        cadre.limites.set(depart.limites());
        resumer();

        VBox racine = new VBox(14, corps, actions);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 980, 600);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setMinWidth(760);
        setMinHeight(600);
    }

    /** Null si la largeur demandée n'est pas un nombre utilisable. */
    Enregistrement lire() {
        int voulue = 0;
        if (taille.getValue() == Enregistrement.Taille.LIBRE) {
            String chiffres = largeur.getText().replaceAll("[\\s\\u00A0\\u202F]|px|pixels", "");
            if (!chiffres.matches("\\d{1,6}") || (voulue = Integer.parseInt(chiffres)) < 16) return null;
        }
        return new Enregistrement(format.getValue(), (int) Math.round(qualite.getValue()), compression.getValue(),
                seizeBits.isSelected(), taille.getValue(), voulue, cadre.limites.get(), informations.isSelected());
    }

    private void resumer() {
        Enregistrement choix = lire();
        resume.getStyleClass().remove("erreur");
        if (choix == null) {
            resume.setText(t("Indiquez une largeur en pixels, par exemple 3000."));
            resume.getStyleClass().add("erreur");
            return;
        }
        if (choix.taille() == Enregistrement.Taille.DETAILS) {
            int[] t = choix.detaillee(detail);
            boolean reduite = t[0] < 0.98 * (choix.limites().droite() - choix.limites().gauche()) * detail[0];
            resume.setText(t("Image obtenue : environ {0} × {1} pixels, soit {2} millions. Le calcul peut être long.", t[0], t[1], Math.round((double) t[0] * t[1] / 1e6))
                    + (reduite ? t(" Le JPEG ne permet pas plus grand : choisissez TIFF pour garder tous les détails.") : ""));
            return;
        }
        try (var c = choix.limites().dans(pleine[0], pleine[1])) {
            int[] t = choix.reduire(c.width(), c.height());
            resume.setText(t("Image obtenue : environ {0} × {1} pixels.", t[0], t[1])
                    + (choix.largeur() > c.width() ? t(" Elle n'est jamais agrandie.") : ""));
        }
    }

    private void limitesModifiees(Enregistrement.Limites l) {
        if (!synchronise) {
            synchronise = true;
            regler(gauche, l.gauche());
            regler(haut, l.haut());
            regler(droite, 1 - l.droite());
            regler(bas, 1 - l.bas());
            synchronise = false;
        }
        resumer();
    }

    private static void regler(Spinner<Double> marge, double part) {
        marge.getValueFactory().setValue(Math.round(1000 * part) / 10.0);
    }

    private void margesModifiees() {
        if (synchronise) return;
        double g = gauche.getValue() / 100, h = haut.getValue() / 100, d = 1 - droite.getValue() / 100, b = 1 - bas.getValue() / 100;
        if (d - g < VueCadre.MINIMUM || b - h < VueCadre.MINIMUM) {       // les deux bords se croiseraient
            limitesModifiees(cadre.limites.get());
            return;
        }
        synchronise = true;
        cadre.limites.set(new Enregistrement.Limites(g, h, d, b));
        synchronise = false;
    }

    private static Spinner<Double> marge(String role) {
        var valeurs = new SpinnerValueFactory.DoubleSpinnerValueFactory(0, 98, 0, 1);
        valeurs.setConverter(new StringConverter<>() {
            @Override
            public String toString(Double v) {
                return v == null ? "0" : Langue.decimal(v).replaceFirst("[.,]0$", "");
            }

            /** Une saisie illisible garde la valeur précédente. */
            @Override
            public Double fromString(String texte) {
                try {
                    return Math.clamp(Double.parseDouble(texte.replace("%", "").replace(',', '.').strip()), 0, 98);
                } catch (NumberFormatException e) {
                    return valeurs.getValue();
                }
            }
        });
        Spinner<Double> s = new Spinner<>(valeurs);
        s.setEditable(true);
        s.setPrefWidth(92);
        s.getEditor().setAccessibleText(t("{0}, en pourcentage", role));
        s.focusedProperty().addListener((o, avant, actif) -> {
            if (!actif) s.commitValue();
        });
        return s;
    }

    private static Label nom(String texte, Node cible) {
        Label l = new Label(texte);
        l.setLabelFor(cible);
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private static VBox champ(String titre, Node cible, Node contenu) {
        Label l = nom(titre, cible);
        l.setStyle("-fx-font-weight: bold;");
        return new VBox(4, l, contenu);
    }

    private static void montrerSi(Node noeud, javafx.beans.value.ObservableValue<Boolean> condition) {
        noeud.visibleProperty().bind(condition);
        noeud.managedProperty().bind(noeud.visibleProperty());
    }
}
