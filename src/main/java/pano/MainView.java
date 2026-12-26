package pano;

import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;

import java.util.function.Consumer;

/** Fenêtre principale : photos en haut, aperçu au centre, actions en bas. Aucune logique ici. */
class MainView extends BorderPane {

    final Button parcourir = new Button("Ajouter des photos…");
    final Button vider = new Button("Tout retirer");
    final Button enregistrer = new Button("Enregistrer le panorama…");
    final Button points = new Button("Points de contrôle…");
    final CheckBox recadrer = new CheckBox("Retirer les bords noirs");
    final ChoiceBox<Type> type = new ChoiceBox<>();
    final CheckBox carteGraphique = new CheckBox("Utiliser la carte graphique");
    final ProgressBar progression = new ProgressBar();
    final Label statut = new Label();
    final ImageView apercu = new ImageView();
    final Slider clairs = curseur("Tons clairs"), moyens = curseur("Tons moyens"), fonces = curseur("Tons foncés");
    final Button tonsNeutres = new Button("Réinitialiser");
    final HBox melangeur = new HBox(10);
    private final HBox vignettes = new HBox(10);
    private final Label invite = new Label("Déposez vos photos ici");

    /** Nature de l'image à produire. */
    enum Type {
        SIMPLE("Panorama simple"), SPHERE("Photo sphérique 360°");

        private final String libelle;

        Type(String libelle) {
            this.libelle = libelle;
        }

        @Override
        public String toString() {
            return libelle;
        }
    }

    MainView() {
        getStyleClass().add("fenetre");
        recadrer.setSelected(true);
        recadrer.visibleProperty().bind(type.valueProperty().isEqualTo(Type.SIMPLE));
        recadrer.managedProperty().bind(recadrer.visibleProperty());
        type.getItems().setAll(Type.values());
        type.setValue(Type.SIMPLE);
        points.visibleProperty().bind(type.valueProperty().isEqualTo(Type.SPHERE));
        points.managedProperty().bind(points.visibleProperty());
        points.setTooltip(new Tooltip("Raccorder à la main les photos non placées"));
        type.setAccessibleText("Type d'image à créer");
        carteGraphique.setDisable(true);          // activée si une carte compatible est détectée

        for (Control c : new Control[]{parcourir, vider, type, points, recadrer}) c.setMinWidth(Region.USE_PREF_SIZE);
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        HBox outils = new HBox(14, parcourir, vider, type, points, ressort, recadrer, carteGraphique);
        outils.setAlignment(Pos.CENTER_LEFT);

        ScrollPane bande = new ScrollPane(vignettes);
        bande.getStyleClass().add("bande");
        bande.setFitToHeight(true);
        bande.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        bande.setMinHeight(150);
        bande.setPrefHeight(150);
        bande.managedProperty().bind(bande.visibleProperty());
        bande.visibleProperty().bind(javafx.beans.binding.Bindings.isNotEmpty(vignettes.getChildren()));
        setTop(new VBox(12, outils, bande));

        invite.getStyleClass().add("invite");
        invite.visibleProperty().bind(apercu.imageProperty().isNull());
        apercu.setPreserveRatio(true);
        apercu.setSmooth(true);
        StackPane centre = new StackPane(invite, apercu);
        centre.getStyleClass().add("apercu");
        centre.setMinSize(0, 0);
        apercu.fitWidthProperty().bind(centre.widthProperty().subtract(24));
        apercu.fitHeightProperty().bind(centre.heightProperty().subtract(24));
        setCenter(centre);

        statut.setWrapText(true);
        statut.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(statut, Priority.ALWAYS);
        progression.setPrefWidth(180);
        progression.setVisible(false);
        enregistrer.getStyleClass().add("principal");
        enregistrer.setMinWidth(Region.USE_PREF_SIZE);
        HBox bas = new HBox(14, statut, progression, enregistrer);
        bas.setAlignment(Pos.CENTER_LEFT);
        for (Slider s : new Slider[]{fonces, moyens, clairs}) {
            Label nom = new Label(s.getAccessibleText()), valeur = new Label();
            nom.setMinWidth(Region.USE_PREF_SIZE);
            nom.setLabelFor(s);
            valeur.setMinWidth(38);
            valeur.textProperty().bind(s.valueProperty().map(v -> "%+d".formatted(Math.round(v.doubleValue())).replace("+0", "0")));
            HBox.setHgrow(s, Priority.ALWAYS);
            melangeur.getChildren().addAll(nom, s, valeur);
        }
        tonsNeutres.setMinWidth(Region.USE_PREF_SIZE);
        tonsNeutres.setOnAction(e -> reinitialiserTons());
        melangeur.getChildren().add(tonsNeutres);
        melangeur.setAlignment(Pos.CENTER_LEFT);
        melangeur.setVisible(false);                  // utile seulement si des expositions sont fusionnées
        melangeur.managedProperty().bind(melangeur.visibleProperty());
        setBottom(new VBox(10, melangeur, bas));
    }

    private static Slider curseur(String nom) {
        Slider s = new Slider(-100, 100, 0);
        s.setBlockIncrement(10);
        s.setMinWidth(60);
        s.setAccessibleText(nom);
        s.setTooltip(new Tooltip("À gauche : " + nom.toLowerCase() + " repris de la photo la plus sombre. "
                + "À droite : de la plus claire."));
        return s;
    }

    Tons tons() {
        return new Tons(Math.round(clairs.getValue()) / 100.0, Math.round(moyens.getValue()) / 100.0,
                Math.round(fonces.getValue()) / 100.0);
    }

    void reinitialiserTons() {
        for (Slider s : new Slider[]{clairs, moyens, fonces}) s.setValue(0);
    }

    void afficherPhotos(Iterable<Photo> photos, Consumer<Photo> retirer) {
        vignettes.getChildren().clear();
        for (Photo photo : photos) {
            ImageView image = new ImageView(photo.vignette());
            image.setPreserveRatio(true);
            image.setFitHeight(95);
            String nom = photo.nom();

            Button croix = new Button("✕");
            croix.getStyleClass().add("croix");
            croix.setTooltip(new Tooltip("Retirer cette photo"));
            croix.setAccessibleText("Retirer " + nom);
            croix.setOnAction(e -> retirer.accept(photo));
            StackPane cadre = new StackPane(image, croix);
            StackPane.setAlignment(croix, Pos.TOP_RIGHT);

            Label legende = new Label(nom);
            legende.setMaxWidth(130);
            VBox vignette = new VBox(4, cadre, legende);
            vignette.setAlignment(Pos.CENTER);
            vignettes.getChildren().add(vignette);
        }
    }

    void afficherStatut(String message, boolean erreur) {
        statut.setText(message);
        statut.getStyleClass().remove("erreur");
        if (erreur) statut.getStyleClass().add("erreur");
    }
}
