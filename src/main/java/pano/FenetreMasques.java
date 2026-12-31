package pano;

import static pano.Langue.t;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Peint sur chaque photo ce qu'il faut effacer du panorama, ou au contraire y montrer. */
class FenetreMasques extends Stage {

    private static final int ANNULATIONS_MAX = 30;

    private final ImageService images;
    private final Map<String, Masque> masques;
    private final Runnable modifie;
    private final Map<String, Deque<Masque>> anciens = new HashMap<>();
    private final HBox bande = new HBox(8);
    private List<Photo> photos = List.of();
    private Photo choisie;

    final VueMasque vue = new VueMasque(this::tracer);
    final ToggleButton effacer = new ToggleButton(t("Effacer")), garder = new ToggleButton(t("Garder")), gomme = new ToggleButton(t("Gomme"));
    final Slider taille = new Slider(4, 100, 25);
    final Button annuler = new Button(t("Annuler le trait")), vider = new Button(t("Tout enlever sur cette photo"));
    final Label message = new Label();

    /** @param masques modifiés directement, par identifiant de photo ; {@code modifie} est appelé après chaque trait */
    FenetreMasques(Window parent, ImageService images, Map<String, Masque> masques, Runnable modifie) {
        this.images = images;
        this.masques = masques;
        this.modifie = modifie;
        initOwner(parent);
        setTitle(t("Masques"));

        Label aide = new Label(t("Choisissez une photo, puis peignez en rouge ce qui doit disparaître du panorama, par exemple un "
                + "passant : une autre photo montrera cet endroit. Peignez en vert ce que cette photo doit montrer. "
                + "Molette : zoom. Bouton droit : déplacer."));
        aide.setWrapText(true);
        aide.setMinHeight(Region.USE_PREF_SIZE);
        ScrollPane defilement = new ScrollPane(bande);
        defilement.getStyleClass().add("bande");
        defilement.setFitToHeight(true);
        defilement.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        defilement.setMinHeight(118);
        defilement.setPrefHeight(118);

        ToggleGroup outils = new ToggleGroup();
        effacer.getStyleClass().add("outil-rouge");
        garder.getStyleClass().add("outil-vert");
        outils.getToggles().addAll(effacer, garder, gomme);
        effacer.setSelected(true);
        outils.selectedToggleProperty().addListener((o, avant, apres) -> {
            if (apres == null) avant.setSelected(true);          // un outil reste toujours choisi
            else vue.teinte = apres == effacer ? Masque.EFFACER : apres == garder ? Masque.GARDER : Masque.RIEN;
        });
        Label nomTaille = new Label(t("Pinceau :"));
        nomTaille.setLabelFor(taille);
        taille.setAccessibleText(t("Taille du pinceau"));
        taille.valueProperty().addListener((o, avant, v) -> vue.rayon = v.doubleValue());
        annuler.setOnAction(e -> annulerTrait());
        vider.setOnAction(e -> tracer(Masque.vierge(choisie.reduite().cols(), choisie.reduite().rows())));
        for (Region r : new Region[]{effacer, garder, gomme, nomTaille, annuler, vider}) r.setMinWidth(Region.USE_PREF_SIZE);
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        HBox barre = new HBox(8, effacer, garder, gomme, nomTaille, taille, ressort, annuler, vider);
        barre.setAlignment(Pos.CENTER_LEFT);

        Button fermer = new Button(t("Fermer"));
        fermer.setCancelButton(true);
        fermer.setMinWidth(Region.USE_PREF_SIZE);
        fermer.setOnAction(e -> hide());
        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        HBox bas = new HBox(14, message, fermer);
        bas.setAlignment(Pos.CENTER_LEFT);

        VBox.setVgrow(vue, Priority.ALWAYS);
        VBox racine = new VBox(10, aide, defilement, barre, vue, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 980, 800);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN), this::annulerTrait);
        setScene(scene);
        setMinWidth(860);
        setMinHeight(600);
    }

    /** Reprend la liste des photos, en gardant si possible celle qui est choisie. */
    void actualiser(List<Photo> nouvelles) {
        photos = List.copyOf(nouvelles);
        anciens.keySet().retainAll(photos.stream().map(Photo::id).toList());
        choisir(choisie != null && photos.contains(choisie) ? choisie : photos.getFirst());
    }

    /** Les masques ont été changés d'ailleurs : les traits d'avant ne correspondent plus. */
    void oublierTraits() {
        anciens.clear();
    }

    /** Montre une photo et son masque. */
    void choisir(Photo photo) {
        boolean meme = photo == choisie;
        choisie = photo;
        if (meme) vue.changer(masque());
        else vue.afficher(images.versImage(photo.reduite()), masque());
        afficherBande();
    }

    private Masque masque() {
        Masque m = masques.get(choisie.id());
        return m != null ? m : Masque.vierge(choisie.reduite().cols(), choisie.reduite().rows());
    }

    private void tracer(Masque nouveau) {
        Deque<Masque> pile = anciens.computeIfAbsent(choisie.id(), id -> new ArrayDeque<>());
        pile.push(masque());
        if (pile.size() > ANNULATIONS_MAX) pile.removeLast();
        enregistrer(nouveau);
    }

    private void annulerTrait() {
        Deque<Masque> pile = choisie == null ? null : anciens.get(choisie.id());
        if (pile != null && !pile.isEmpty()) enregistrer(pile.pop());
    }

    private void enregistrer(Masque m) {
        if (m.vide()) masques.remove(choisie.id());
        else masques.put(choisie.id(), m);
        vue.changer(m);
        afficherBande();
        modifie.run();
    }

    private void afficherBande() {
        boolean auClavier = bande.getChildren().stream().anyMatch(Node::isFocused);
        bande.getChildren().setAll(photos.stream().map(p -> {
            ImageView image = new ImageView(p.vignette());
            image.setPreserveRatio(true);
            image.setFitHeight(62);
            ToggleButton b = new ToggleButton((masques.containsKey(p.id()) ? "● " : "") + p.nom(), image);
            b.setMnemonicParsing(false);                     // sinon « IMG_0201 » perd son trait de soulignement
            b.setContentDisplay(ContentDisplay.TOP);
            b.getStyleClass().add("vignette");
            b.setMaxWidth(130);
            b.setSelected(p == choisie);
            b.setAccessibleText(p.nom() + (masques.containsKey(p.id()) ? t(", avec un masque") : ""));
            b.setOnAction(e -> choisir(p));
            return b;
        }).toList());
        if (auClavier) bande.getChildren().get(photos.indexOf(choisie)).requestFocus();
        annuler.setDisable(anciens.getOrDefault(choisie.id(), new ArrayDeque<>()).isEmpty());
        vider.setDisable(!masques.containsKey(choisie.id()));
    }
}
