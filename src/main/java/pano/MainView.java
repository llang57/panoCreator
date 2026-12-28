package pano;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
import javafx.scene.text.TextAlignment;
import javafx.util.StringConverter;

import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Fenêtre principale : photos en haut, aperçu au centre, actions en bas. Aucune logique ici. */
class MainView extends BorderPane {

    final MenuItem parcourir = new MenuItem("Ajouter des photos…");
    final MenuItem objectifs = new MenuItem("Objectif des photos…");
    final MenuItem ouvrirProjet = new MenuItem("Ouvrir un projet…");
    final MenuItem enregistrerProjet = new MenuItem("Enregistrer le projet");
    final MenuItem reprendreReglages = new MenuItem("Reprendre les réglages d'un projet…");
    final MenuItem enregistrerProjetSous = new MenuItem("Enregistrer le projet sous…");
    final MenuItem publier = new MenuItem("Publier en page web…"), lots = new MenuItem("Traitement par lots…");
    final MenuItem cube = new MenuItem("Exporter en faces de cube…");
    final MenuItem extraireSol = new MenuItem("Extraire le nadir…"), remettreSol = new MenuItem("Remettre le nadir retouché…"),
            retirerSol = new MenuItem("Retirer la retouche");
    private final Menu sol = new Menu("Retouche du nadir", null, extraireSol, remettreSol, retirerSol);
    final MenuItem annuler = new MenuItem("Annuler"), retablir = new MenuItem("Rétablir");
    final MenuItem voir = new MenuItem("Visualiser le résultat");
    final MenuItem ouvrirPanorama = new MenuItem("Visualiser un panorama enregistré…");
    final MenuItem vider = new MenuItem("Tout retirer");
    final Button enregistrer = new Button("Enregistrer le panorama…");
    final MenuItem aide = new MenuItem("Mode d'emploi");
    final MenuItem aPropos = new MenuItem("À propos de PanoCreator");
    /** Vrai pour une photo sphérique, choisie ou reconnue : ses options diffèrent de celles d'un panorama. */
    final BooleanProperty enSphere = new SimpleBooleanProperty();
    /** Vrai pour une surface plate : ni orientation, ni projection, ni visite. */
    final BooleanProperty enPlat = new SimpleBooleanProperty();
    final MenuItem points = new MenuItem("Points de contrôle…");
    final MenuItem masques = new MenuItem("Masques…");
    final MenuItem couleurs = new MenuItem("Couleurs…");
    final MenuItem defaut = new MenuItem("Effacer un défaut…");
    final ToggleButton effacer = new ToggleButton();       // le même outil, dans le ruban
    final Ruban ruban = new Ruban();
    /** Remplace la barre d'orientation pendant qu'on entoure des défauts. */
    final VBox recouvrement = new VBox(8);
    /** Forme du morceau copié : étirements en puissances de deux, rotation en degrés, trapèze en centièmes. */
    final Slider largeurCopie = new Slider(-100, 100, 0), hauteurCopie = new Slider(-100, 100, 0), rotationCopie = new Slider(-90, 90, 0),
            trapezeCopie = new Slider(-100, 100, 0);
    final Button formeNeutre = new Button("Réinitialiser");
    final HBox deformation = new HBox(10);
    final Button ailleurs = new Button("Copier un autre endroit"), oterDefaut = new Button("Retirer la dernière retouche"),
            terminerDefauts = new Button("Terminer");
    final CheckMenuItem recadrer = new CheckMenuItem("Retirer les bords noirs");
    final ChoiceBox<Type> type = new ChoiceBox<>();
    final ChoiceBox<ProjectionSortie> projection = new ChoiceBox<>();
    final Slider reglage = new Slider();
    final HBox reglageProjection = new HBox(10);
    private final Label nomReglage = new Label(), valeurReglage = new Label();
    final CheckBox carteGraphique = new CheckBox("Utiliser la carte graphique");      // montrée dans les paramètres
    final MenuItem parametres = new MenuItem("Paramètres…");
    final ProgressBar progression = new ProgressBar();
    final Label statut = new Label();
    /** Reçoit la position d'un clic dans l'aperçu, de 0 à 1. */
    BiConsumer<Double, Double> pointer = (u, v) -> { };
    final VueApercu apercu = new VueApercu((u, v) -> pointer.accept(u, v));
    final Button zoomMoins = fleche("−", "Réduire"), zoomPlus = fleche("+", "Agrandir"), imageEntiere = new Button("Image entière");
    final Slider clairs = curseur("Tons clairs"), moyens = curseur("Tons moyens"), fonces = curseur("Tons foncés");
    final Button tonsNeutres = new Button("Réinitialiser");
    final HBox melangeur = new HBox(10);
    final ToggleButton centrer = new ToggleButton(), tourner = new ToggleButton(), suivre = new ToggleButton();
    final CheckBox horizonDroit = new CheckBox("Garder l'horizon droit");
    final Button pencherGauche = fleche("↺", "Pencher l'image vers la gauche"), pencherDroite = fleche("↻", "Pencher l'image vers la droite"),
            monter = fleche("▲", "Faire monter l'image"), descendre = fleche("▼", "Faire descendre l'image");
    final ChoiceBox<Double> pas = new ChoiceBox<>();
    final Button orientationNeutre = new Button("Orientation automatique");
    final FlowPane orientation = new FlowPane(10, 6);          // passe à la ligne dans une petite fenêtre
    private final HBox vignettes = new HBox(10);
    private final Label invite = new Label("Déposez vos photos ici,\nou cliquez pour les choisir");

    /** Nature de l'image à produire. */
    enum Type {
        AUTO("Automatique"), SIMPLE("Panorama simple"), SPHERE("Photo sphérique 360°"),
        PLAT("Document ou mur, à plat");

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
        recadrer.visibleProperty().bind(enSphere.not());
        type.getItems().setAll(Type.values());
        type.setValue(Type.AUTO);
        cube.visibleProperty().bind(enSphere);
        sol.visibleProperty().bind(enSphere);
        type.setAccessibleText("Type d'image à créer");
        type.setTooltip(new Tooltip("Laissez « Automatique » pour un panorama. Choisissez « Document ou mur » pour une carte, une affiche ou une "
                + "fresque photographiée en plusieurs fois, en vous déplaçant devant elle."));
        carteGraphique.setDisable(true);          // activée si une carte compatible est détectée

        MenuItem enregistrerMenu = new MenuItem(enregistrer.getText());
        enregistrerMenu.disableProperty().bind(enregistrer.disabledProperty());
        enregistrerMenu.setOnAction(e -> enregistrer.fire());
        parcourir.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN));
        enregistrerMenu.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN));
        ouvrirProjet.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN));
        enregistrerProjet.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN, KeyCombination.SHIFT_DOWN));
        annuler.setAccelerator(new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN));
        retablir.setAccelerator(new KeyCodeCombination(KeyCode.Y, KeyCombination.SHORTCUT_DOWN));
        parametres.setAccelerator(new KeyCodeCombination(KeyCode.COMMA, KeyCombination.SHORTCUT_DOWN));
        voir.setAccelerator(new KeyCodeCombination(KeyCode.F5));
        aide.setAccelerator(new KeyCodeCombination(KeyCode.F1));
        MenuBar menus = new MenuBar(
                new Menu("Fichier", null, parcourir, enregistrerMenu, publier, cube, new SeparatorMenuItem(),
                        ouvrirProjet, enregistrerProjet, enregistrerProjetSous, reprendreReglages, new SeparatorMenuItem(),
                        voir, ouvrirPanorama, new SeparatorMenuItem(), lots, new SeparatorMenuItem(), vider),
                new Menu("Édition", null, annuler, retablir),
                new Menu("Options", null, couleurs, defaut, masques, points, sol, objectifs, recadrer, new SeparatorMenuItem(), parametres),
                new Menu("Aide", null, aide, new SeparatorMenuItem(), aPropos));
        menus.setMinWidth(Region.USE_PREF_SIZE);
        type.setMinWidth(Region.USE_PREF_SIZE);
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        Label creer = new Label("Image à créer :");
        creer.setLabelFor(type);
        Label maniere = new Label("Projection :");
        maniere.setLabelFor(projection);
        projection.setMinWidth(Region.USE_PREF_SIZE);
        Tooltip explication = new Tooltip();
        explication.setWrapText(true);
        explication.setMaxWidth(340);
        explication.textProperty().bind(projection.valueProperty().map(p -> p.description).orElse(""));
        projection.setTooltip(explication);
        projection.accessibleHelpProperty().bind(explication.textProperty());
        for (Region r : new Region[]{maniere, projection}) {
            r.visibleProperty().bind(enPlat.not());
            r.managedProperty().bind(r.visibleProperty());
        }
        HBox outils = new HBox(10, menus, ressort, creer, type, maniere, projection, Ruban.seul("Paramètres", Ruban.ROUE, parametres));
        outils.setAlignment(Pos.CENTER_LEFT);

        preparerRuban();
        ScrollPane bande = new ScrollPane(vignettes);
        bande.getStyleClass().add("bande");
        bande.setFitToHeight(true);
        bande.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        bande.setMinHeight(150);
        bande.setPrefHeight(150);
        bande.managedProperty().bind(bande.visibleProperty());
        bande.visibleProperty().bind(javafx.beans.binding.Bindings.isNotEmpty(vignettes.getChildren()));
        reglage.setPrefWidth(260);
        reglage.setTooltip(new Tooltip("Double-cliquez pour revenir à la valeur de départ"));
        nomReglage.setLabelFor(reglage);
        valeurReglage.setMinWidth(48);
        reglageProjection.getChildren().setAll(nomReglage, reglage, valeurReglage);
        reglageProjection.setAlignment(Pos.CENTER_RIGHT);
        reglageProjection.setVisible(false);
        reglageProjection.managedProperty().bind(reglageProjection.visibleProperty());
        setTop(new VBox(10, outils, ruban, reglageProjection, bande));

        invite.getStyleClass().add("invite");
        invite.setTextAlignment(TextAlignment.CENTER);
        invite.setAlignment(Pos.CENTER);
        invite.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        invite.setCursor(Cursor.HAND);
        invite.setOnMouseClicked(e -> {
            if (!parcourir.isDisable()) parcourir.fire();
        });
        invite.visibleProperty().bind(apercu.imageProperty().isNull());
        apercu.visee.bind(centrer.selectedProperty());
        apercu.tournant.bind(tourner.selectedProperty());
        apercu.tracant.bind(suivre.selectedProperty());
        zoomMoins.setOnAction(e -> apercu.zoomer(0.8));
        zoomPlus.setOnAction(e -> apercu.zoomer(1.25));
        imageEntiere.setOnAction(e -> apercu.montrerEntiere());
        zoomMoins.disableProperty().bind(apercu.entiereProperty());
        imageEntiere.disableProperty().bind(apercu.entiereProperty());
        imageEntiere.setMinWidth(Region.USE_PREF_SIZE);
        HBox zoom = new HBox(4, zoomMoins, zoomPlus, imageEntiere);
        zoom.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        zoom.setPadding(new Insets(8));
        zoom.setPickOnBounds(false);
        zoom.visibleProperty().bind(apercu.imageProperty().isNotNull());
        StackPane.setAlignment(zoom, Pos.BOTTOM_RIGHT);
        StackPane centre = new StackPane(invite, apercu, zoom);
        centre.getStyleClass().add("apercu");
        centre.setMinSize(0, 0);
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
        preparerOrientation();
        Label consigne = new Label("Entourez un défaut avec la souris : il est recouvert par un endroit voisin. Si le résultat ne convient pas, "
                + "cliquez sur l'endroit à copier. Molette : zoom. Bouton droit : déplacer.");
        consigne.setWrapText(true);
        consigne.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(consigne, Priority.ALWAYS);
        for (Button b : new Button[]{ailleurs, oterDefaut, terminerDefauts}) b.setMinWidth(Region.USE_PREF_SIZE);
        HBox gestes = new HBox(10, consigne, ailleurs, oterDefaut, terminerDefauts);
        gestes.setAlignment(Pos.CENTER_LEFT);
        deformer("Largeur", largeurCopie, "Rétrécit ou élargit le morceau copié", v -> Math.round(100 * Math.pow(2, v / 100)) + " %");
        deformer("Hauteur", hauteurCopie, "Tasse ou allonge le morceau copié", v -> Math.round(100 * Math.pow(2, v / 100)) + " %");
        deformer("Rotation", rotationCopie, "Tourne le morceau copié", v -> Math.round(v) + "°");
        deformer("Trapèze", trapezeCopie, "Élargit le haut (à gauche) ou le bas (à droite) du morceau copié", v -> Math.round(v) + " %");
        formeNeutre.setMinWidth(Region.USE_PREF_SIZE);
        deformation.getChildren().add(formeNeutre);
        deformation.setAlignment(Pos.CENTER_LEFT);
        recouvrement.getChildren().setAll(gestes, deformation);
        recouvrement.setVisible(false);
        recouvrement.managedProperty().bind(recouvrement.visibleProperty());
        setBottom(new VBox(10, orientation, recouvrement, melangeur, bas));
    }

    private void preparerRuban() {
        ruban.ajouter("Ouvrir\nun projet", Ruban.OUVRIR, "Reprendre un travail enregistré", ouvrirProjet);
        ruban.ajouter("Enregistrer\nle projet", Ruban.DISQUETTE, "Garder la liste des photos et vos réglages, pour reprendre plus tard", enregistrerProjet);
        ruban.separer();
        ruban.ajouter("Ajouter\ndes photos", Ruban.PHOTOS, "Choisir les photos à assembler", parcourir);
        ruban.ajouter("Annuler\n", Ruban.ANNULER, "Revenir en arrière", annuler);
        ruban.ajouter("Rétablir\n", Ruban.RETABLIR, "Refaire ce qui vient d'être annulé", retablir);
        ruban.separer();
        ruban.ajouter("Choisir\nle centre", Ruban.CENTRE, "Cliquez ensuite dans l'image sur le point à placer au centre", centrer);
        ruban.ajouter("Tourner\nà la souris", Ruban.TOURNER, "Faites glisser l'image : en largeur pour changer le centre, en hauteur pour monter ou "
                + "descendre l'horizon, avec le bouton droit pour pencher.", tourner);
        ruban.ajouter("Redresser\nles murs", Ruban.MUR, "Tracez une ligne du haut en bas d'un mur, d'une porte ou d'un poteau : il sera remis d'aplomb. "
                + "Une seconde ligne, loin de la première, corrige aussi les murs qui penchent en avant ou en arrière.", suivre);
        for (ToggleButton b : new ToggleButton[]{centrer, tourner, suivre}) b.disableProperty().bind(orientation.disabledProperty().or(enPlat));
        ruban.separer();
        ruban.ajouter("Couleurs\n", Ruban.PALETTE, "Luminosité, contraste, chaleur et saturation de l'image", couleurs);
        ruban.ajouter("Effacer\nun défaut", Ruban.PANSEMENT, "Entourez un câble, une tache ou un trépied : il est recouvert par un endroit voisin", effacer);
        effacer.disableProperty().bind(defaut.disableProperty());
        apercu.entourant.addListener((o, avant, oui) -> effacer.setSelected(oui));
        effacer.setOnAction(e -> {
            if (apercu.entourant.get()) terminerDefauts.fire();
            else defaut.fire();
            effacer.setSelected(apercu.entourant.get());
        });
        ruban.ajouter("Masques\n", Ruban.PINCEAU, "Peignez un passant sur une photo : le panorama montrera cet endroit d'après une autre", masques);
        ruban.ajouter("Points de\ncontrôle", Ruban.POINTS, "Raccorder à la main une photo mal placée, ou retirer les mauvais points", points);
        ruban.ajouter("Objectif\ndes photos", Ruban.APPAREIL, "Indiquer l'objectif, si le programme ne l'a pas reconnu", objectifs);
        ruban.ajouter("Retouche\ndu nadir", Ruban.SOL, "Le nadir est ce qui se trouve sous l'appareil : effacez-y le trépied dans un autre logiciel, puis remettez l'image à sa place", sol);
        ruban.separer();
        ruban.ajouter("Visualiser\nle résultat", Ruban.OEIL, "Regarder autour de soi dans le panorama", voir);
        ruban.ajouter("Publier en\npage web", Ruban.GLOBE, "Créer une page à envoyer ou à mettre en ligne", publier);
    }

    private void preparerOrientation() {
        horizonDroit.setSelected(true);
        horizonDroit.setTooltip(new Tooltip("Sert avec « Choisir le centre » et « Tourner à la souris ». Cochée : le point est centré en largeur seulement. "
                + "Décochée : aussi en hauteur, mais l'horizon se courbe."));
        pas.getItems().setAll(0.2, 1.0, 5.0, 45.0, 90.0);
        pas.setValue(1.0);
        pas.setConverter(new StringConverter<>() {
            @Override
            public String toString(Double d) {
                return d == null ? "" : (d < 1 ? "0,2" : String.valueOf(d.intValue())) + "°";
            }

            @Override
            public Double fromString(String s) {
                return null;
            }
        });
        pas.setAccessibleText("Angle de chaque clic");
        pas.setTooltip(new Tooltip("Angle de chaque clic"));
        Label redresser = new Label("Redresser :");
        for (Region r : new Region[]{horizonDroit, redresser, pas, orientationNeutre}) r.setMinWidth(Region.USE_PREF_SIZE);
        Separator trait = new Separator(Orientation.VERTICAL);
        trait.setPrefHeight(28);
        orientation.getChildren().setAll(horizonDroit, trait, redresser, pencherGauche, pencherDroite, monter, descendre, pas, orientationNeutre);
        orientation.setAlignment(Pos.CENTER_LEFT);
        orientation.managedProperty().bind(orientation.visibleProperty());
    }

    private static Button fleche(String signe, String role) {
        Button b = new Button(signe);
        b.getStyleClass().add("fleche");
        b.setAccessibleText(role);
        b.setTooltip(new Tooltip(role));
        return b;
    }

    /** Adapte le curseur à la projection ; {@code max} : au-delà, il n'aurait plus d'effet. */
    void presenterReglage(MiseAPlat mise, double max) {
        ProjectionSortie type = mise.type();
        boolean utile = type.reglage != null && max >= type.min + 5;
        reglageProjection.setVisible(utile);
        if (!utile) return;
        reglage.setMin(type.min);
        reglage.setMax(max);
        reglage.setBlockIncrement(type.enLargeur() ? 5 : 2);
        reglage.setValue(mise.reglage());
        nomReglage.setText(type.reglage + " :");
        reglage.setAccessibleText(type.reglage);
        valeurReglage.textProperty().bind(reglage.valueProperty().map(v -> Math.round(v.doubleValue()) + type.unite));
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

    private void deformer(String nom, Slider s, String bulle, java.util.function.DoubleFunction<String> valeur) {
        Label titre = new Label();
        titre.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> nom + " " + valeur.apply(s.getValue()), s.valueProperty()));
        titre.setLabelFor(s);
        titre.setMinWidth(100);                       // la largeur du nombre ne doit pas faire bouger les curseurs
        s.setBlockIncrement(1);
        s.setMinWidth(50);
        s.setAccessibleText(nom);
        s.setTooltip(new Tooltip(bulle + ". Double-cliquez pour revenir au milieu."));
        s.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) s.setValue(0);
        });
        HBox.setHgrow(s, Priority.ALWAYS);
        deformation.getChildren().addAll(titre, s);
    }

    Tampon.Forme forme() {
        return new Tampon.Forme(Math.pow(2, Math.round(largeurCopie.getValue()) / 100.0), Math.pow(2, Math.round(hauteurCopie.getValue()) / 100.0),
                Math.round(rotationCopie.getValue()), Math.round(trapezeCopie.getValue()) / 100.0);
    }

    void regler(Tampon.Forme f) {
        largeurCopie.setValue(Math.round(100 * Math.log(f.largeur()) / Math.log(2)));
        hauteurCopie.setValue(Math.round(100 * Math.log(f.hauteur()) / Math.log(2)));
        rotationCopie.setValue(f.rotation());
        trapezeCopie.setValue(100 * f.trapeze());
    }

    boolean deformationEnCours() {
        return largeurCopie.isValueChanging() || hauteurCopie.isValueChanging() || rotationCopie.isValueChanging() || trapezeCopie.isValueChanging();
    }

    Tons tons() {
        return new Tons(Math.round(clairs.getValue()) / 100.0, Math.round(moyens.getValue()) / 100.0,
                Math.round(fonces.getValue()) / 100.0);
    }

    void regler(Tons t) {
        clairs.setValue(100 * t.clairs());
        moyens.setValue(100 * t.moyens());
        fonces.setValue(100 * t.fonces());
    }

    void reinitialiserTons() {
        for (Slider s : new Slider[]{clairs, moyens, fonces}) s.setValue(0);
    }

    /** @param utiliser reçoit la photo et le nouvel état de sa case */
    void afficherPhotos(Iterable<Photo> photos, Set<String> exclues, Consumer<Photo> retirer, BiConsumer<Photo, Boolean> utiliser) {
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
            CheckBox utilisee = new CheckBox();
            utilisee.getStyleClass().add("utilisee");
            utilisee.setTooltip(new Tooltip("Décochez pour faire le panorama sans cette photo, sans la retirer"));
            utilisee.setAccessibleText("Utiliser " + nom);
            utilisee.setSelected(!exclues.contains(photo.id()));
            image.opacityProperty().bind(utilisee.selectedProperty().map(oui -> oui ? 1 : 0.3));
            utilisee.setOnAction(e -> utiliser.accept(photo, utilisee.isSelected()));
            StackPane cadre = new StackPane(image, croix, utilisee);
            StackPane.setAlignment(croix, Pos.TOP_RIGHT);
            StackPane.setAlignment(utilisee, Pos.TOP_LEFT);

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
