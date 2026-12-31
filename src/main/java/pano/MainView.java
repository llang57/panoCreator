package pano;

import static pano.Langue.t;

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

    final MenuItem parcourir = new MenuItem(t("Ajouter des photos…"));
    final MenuItem grille = new MenuItem(t("Photos prises en grille…"));
    final MenuItem objectifs = new MenuItem(t("Objectif des photos…"));
    final MenuItem ouvrirProjet = new MenuItem(t("Ouvrir un projet…"));
    final MenuItem enregistrerProjet = new MenuItem(t("Enregistrer le projet"));
    final MenuItem reprendreReglages = new MenuItem(t("Reprendre les réglages d'un projet…"));
    final MenuItem enregistrerProjetSous = new MenuItem(t("Enregistrer le projet sous…"));
    final MenuItem publier = new MenuItem(t("Publier en page web…")), publierDetails = new MenuItem(t("Publier avec tous les détails (gigapixel)…")), lots = new MenuItem(t("Traitement par lots…"));
    final MenuItem cube = new MenuItem(t("Exporter en faces de cube…"));
    final MenuItem extraireSol = new MenuItem(t("Extraire le nadir…")), remettreSol = new MenuItem(t("Remettre le nadir retouché…")),
            retirerSol = new MenuItem(t("Retirer la retouche"));
    private final Menu sol = new Menu(t("Retouche du nadir"), null, extraireSol, remettreSol, retirerSol);
    final MenuItem annuler = new MenuItem(t("Annuler")), retablir = new MenuItem(t("Rétablir"));
    final MenuItem voir = new MenuItem(t("Visualiser le résultat"));
    final MenuItem ouvrirPanorama = new MenuItem(t("Visualiser un panorama enregistré…"));
    final MenuItem vider = new MenuItem(t("Tout retirer"));
    final Button enregistrer = new Button(t("Enregistrer le panorama…"));
    final MenuItem aide = new MenuItem(t("Mode d'emploi"));
    final MenuItem aPropos = new MenuItem(t("À propos de PanoCreator"));
    /** Vrai pour une photo sphérique, choisie ou reconnue : ses options diffèrent de celles d'un panorama. */
    final BooleanProperty enSphere = new SimpleBooleanProperty();
    /** Vrai pour une surface plate : ni orientation, ni projection, ni visite. */
    final BooleanProperty enPlat = new SimpleBooleanProperty();
    final MenuItem points = new MenuItem(t("Points de contrôle…"));
    final MenuItem masques = new MenuItem(t("Masques…"));
    final MenuItem couleurs = new MenuItem(t("Couleurs…"));
    final MenuItem defaut = new MenuItem(t("Effacer un défaut…"));
    /** Le même outil, dans le ruban. */
    final ToggleButton effacer = new ToggleButton();
    final Ruban ruban = new Ruban();
    /** Remplace la barre d'orientation pendant qu'on entoure des défauts. */
    final VBox recouvrement = new VBox(8);
    /** Forme du morceau copié : étirements en puissances de deux, rotation en degrés, trapèze en centièmes. */
    final Slider largeurCopie = new Slider(-100, 100, 0), hauteurCopie = new Slider(-100, 100, 0), rotationCopie = new Slider(-90, 90, 0),
            trapezeCopie = new Slider(-100, 100, 0);
    final Button formeNeutre = new Button(t("Réinitialiser"));
    final HBox deformation = new HBox(10);
    final Button ailleurs = new Button(t("Copier un autre endroit")), oterDefaut = new Button(t("Retirer la dernière retouche")),
            terminerDefauts = new Button(t("Terminer"));
    final CheckMenuItem recadrer = new CheckMenuItem(t("Retirer les bords noirs"));
    final ChoiceBox<Type> type = new ChoiceBox<>();
    final ChoiceBox<ProjectionSortie> projection = new ChoiceBox<>();
    final Slider reglage = new Slider();
    final HBox reglageProjection = new HBox(10);
    private final Label nomReglage = new Label(), valeurReglage = new Label();
    /** Montrée dans la fenêtre des paramètres. */
    final CheckBox carteGraphique = new CheckBox(t("Utiliser la carte graphique"));
    final MenuItem parametres = new MenuItem(t("Paramètres…"));
    final ProgressBar progression = new ProgressBar();
    final Button arreter = new Button(t("Arrêter"));
    final Label statut = new Label();
    /** Reçoit la position d'un clic dans l'aperçu, de 0 à 1. */
    BiConsumer<Double, Double> pointer = (u, v) -> { };
    final VueApercu apercu = new VueApercu((u, v) -> pointer.accept(u, v));
    final Button zoomMoins = fleche("−", t("Réduire")), zoomPlus = fleche("+", t("Agrandir")), imageEntiere = new Button(t("Image entière"));
    final Slider clairs = curseur(t("Tons clairs")), moyens = curseur(t("Tons moyens")), fonces = curseur(t("Tons foncés"));
    final Button tonsNeutres = new Button(t("Réinitialiser"));
    final HBox melangeur = new HBox(10);
    final ToggleButton centrer = new ToggleButton(), tourner = new ToggleButton(), suivre = new ToggleButton();
    final CheckBox horizonDroit = new CheckBox(t("Garder l'horizon droit"));
    final Button pencherGauche = fleche("↺", t("Pencher l'image vers la gauche")), pencherDroite = fleche("↻", t("Pencher l'image vers la droite")),
            monter = fleche("▲", t("Faire monter l'image")), descendre = fleche("▼", t("Faire descendre l'image"));
    final ChoiceBox<Double> pas = new ChoiceBox<>();
    final Button orientationNeutre = new Button(t("Orientation automatique"));
    final FlowPane orientation = new FlowPane(10, 6);          // passe à la ligne dans une petite fenêtre
    private final HBox vignettes = new HBox(10);
    private final Label invite = new Label(t("Déposez vos photos ici,\nou cliquez pour les choisir"));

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
            return t(libelle);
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
        type.setAccessibleText(t("Type d'image à créer"));
        type.setTooltip(new Tooltip(t("Laissez « Automatique » pour un panorama. Choisissez « Document ou mur » pour une carte, une "
                + "affiche ou une fresque photographiée en plusieurs fois, en vous déplaçant devant elle.")));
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
                new Menu(t("Fichier"), null, parcourir, enregistrerMenu, publier, publierDetails, cube, new SeparatorMenuItem(),
                        ouvrirProjet, enregistrerProjet, enregistrerProjetSous, reprendreReglages, new SeparatorMenuItem(),
                        voir, ouvrirPanorama, new SeparatorMenuItem(), lots, new SeparatorMenuItem(), vider),
                new Menu(t("Édition"), null, annuler, retablir),
                new Menu(t("Options"), null, couleurs, defaut, masques, points, sol, objectifs, grille, recadrer, new SeparatorMenuItem(), parametres),
                new Menu(t("Aide"), null, aide, new SeparatorMenuItem(), aPropos));
        menus.setMinWidth(Region.USE_PREF_SIZE);
        type.setMinWidth(Region.USE_PREF_SIZE);
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        Label creer = new Label(t("Image à créer :"));
        creer.setLabelFor(type);
        Label maniere = new Label(t("Projection :"));
        maniere.setLabelFor(projection);
        projection.setMinWidth(Region.USE_PREF_SIZE);
        Tooltip explication = new Tooltip();
        explication.setWrapText(true);
        explication.setMaxWidth(340);
        explication.textProperty().bind(projection.valueProperty().map(p -> t(p.description)).orElse(""));
        projection.setTooltip(explication);
        projection.accessibleHelpProperty().bind(explication.textProperty());
        for (Region r : new Region[]{maniere, projection}) {
            r.visibleProperty().bind(enPlat.not());
            r.managedProperty().bind(r.visibleProperty());
        }
        HBox outils = new HBox(10, menus, ressort, creer, type, maniere, projection, Ruban.seul(t("Paramètres"), Ruban.ROUE, parametres));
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
        reglage.setTooltip(new Tooltip(t("Double-cliquez pour revenir à la valeur de départ")));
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
        arreter.setVisible(false);
        arreter.managedProperty().bind(arreter.visibleProperty());
        arreter.setMinWidth(Region.USE_PREF_SIZE);
        enregistrer.getStyleClass().add("principal");
        enregistrer.setMinWidth(Region.USE_PREF_SIZE);
        HBox bas = new HBox(14, statut, progression, arreter, enregistrer);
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
        Label consigne = new Label(t("Entourez un défaut avec la souris : il est recouvert par un endroit voisin. Si le résultat ne "
                + "convient pas, cliquez sur l'endroit à copier. Molette : zoom. Bouton droit : déplacer."));
        consigne.setWrapText(true);
        consigne.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(consigne, Priority.ALWAYS);
        for (Button b : new Button[]{ailleurs, oterDefaut, terminerDefauts}) b.setMinWidth(Region.USE_PREF_SIZE);
        HBox gestes = new HBox(10, consigne, ailleurs, oterDefaut, terminerDefauts);
        gestes.setAlignment(Pos.CENTER_LEFT);
        deformer(t("Largeur"), largeurCopie, t("Rétrécit ou élargit le morceau copié"), v -> pourcent(100 * Math.pow(2, v / 100)));
        deformer(t("Hauteur"), hauteurCopie, t("Tasse ou allonge le morceau copié"), v -> pourcent(100 * Math.pow(2, v / 100)));
        deformer(t("Rotation"), rotationCopie, t("Tourne le morceau copié"), v -> Math.round(v) + "°");
        deformer(t("Trapèze"), trapezeCopie, t("Élargit le haut (à gauche) ou le bas (à droite) du morceau copié"), MainView::pourcent);
        formeNeutre.setMinWidth(Region.USE_PREF_SIZE);
        deformation.getChildren().add(formeNeutre);
        deformation.setAlignment(Pos.CENTER_LEFT);
        recouvrement.getChildren().setAll(gestes, deformation);
        recouvrement.setVisible(false);
        recouvrement.managedProperty().bind(recouvrement.visibleProperty());
        setBottom(new VBox(10, orientation, recouvrement, melangeur, bas));
    }

    private void preparerRuban() {
        ruban.ajouter(t("Ouvrir\nun projet"), Ruban.OUVRIR, t("Reprendre un travail enregistré"), ouvrirProjet);
        ruban.ajouter(t("Enregistrer\nle projet"), Ruban.DISQUETTE, t("Garder la liste des photos et vos réglages, pour reprendre plus tard"), enregistrerProjet);
        ruban.separer();
        ruban.ajouter(t("Ajouter\ndes photos"), Ruban.PHOTOS, t("Choisir les photos à assembler"), parcourir);
        ruban.ajouter(t("Annuler\n"), Ruban.ANNULER, t("Revenir en arrière"), annuler);
        ruban.ajouter(t("Rétablir\n"), Ruban.RETABLIR, t("Refaire ce qui vient d'être annulé"), retablir);
        ruban.separer();
        ruban.ajouter(t("Choisir\nle centre"), Ruban.CENTRE, t("Cliquez ensuite dans l'image sur le point à placer au centre"), centrer);
        ruban.ajouter(t("Tourner\nà la souris"), Ruban.TOURNER, t("Faites glisser l'image : en largeur pour changer le centre, en hauteur pour monter ou descendre "
                + "l'horizon, avec le bouton droit pour pencher."), tourner);
        ruban.ajouter(t("Redresser\nles murs"), Ruban.MUR, t("Tracez une ligne du haut en bas d'un mur, d'une porte ou d'un poteau : il sera remis d'aplomb. Une "
                + "seconde ligne, loin de la première, corrige aussi les murs qui penchent en avant ou en arrière."), suivre);
        for (ToggleButton b : new ToggleButton[]{centrer, tourner, suivre}) b.disableProperty().bind(orientation.disabledProperty().or(enPlat));
        ruban.separer();
        ruban.ajouter(t("Couleurs\n"), Ruban.PALETTE, t("Luminosité, contraste, chaleur et saturation de l'image"), couleurs);
        ruban.ajouter(t("Effacer\nun défaut"), Ruban.PANSEMENT, t("Entourez un câble, une tache ou un trépied : il est recouvert par un endroit voisin"), effacer);
        effacer.disableProperty().bind(defaut.disableProperty());
        apercu.entourant.addListener((o, avant, oui) -> effacer.setSelected(oui));
        effacer.setOnAction(e -> {
            if (apercu.entourant.get()) terminerDefauts.fire();
            else defaut.fire();
            effacer.setSelected(apercu.entourant.get());
        });
        ruban.ajouter(t("Masques\n"), Ruban.PINCEAU, t("Peignez un passant sur une photo : le panorama montrera cet endroit d'après une autre"), masques);
        ruban.ajouter(t("Points de\ncontrôle"), Ruban.POINTS, t("Raccorder à la main une photo mal placée, ou retirer les mauvais points"), points);
        ruban.ajouter(t("Objectif\ndes photos"), Ruban.APPAREIL, t("Indiquer l'objectif, si le programme ne l'a pas reconnu"), objectifs);
        ruban.ajouter(t("Retouche\ndu nadir"), Ruban.SOL, t("Le nadir est ce qui se trouve sous l'appareil : effacez-y le trépied dans un autre logiciel, puis "
                + "remettez l'image à sa place"), sol);
        ruban.separer();
        ruban.ajouter(t("Visualiser\nle résultat"), Ruban.OEIL, t("Regarder autour de soi dans le panorama"), voir);
        ruban.ajouter(t("Publier en\npage web"), Ruban.GLOBE, t("Créer une page à envoyer ou à mettre en ligne"), publier);
    }

    private void preparerOrientation() {
        horizonDroit.setSelected(true);
        horizonDroit.setTooltip(new Tooltip(t("Sert avec « Choisir le centre » et « Tourner à la souris ». Cochée : le point est centré en largeur "
                + "seulement. Décochée : aussi en hauteur, mais l'horizon se courbe.")));
        pas.getItems().setAll(0.2, 1.0, 5.0, 45.0, 90.0);
        pas.setValue(1.0);
        pas.setConverter(new StringConverter<>() {
            @Override
            public String toString(Double d) {
                return d == null ? "" : (d < 1 ? t("0,2") : String.valueOf(d.intValue())) + "°";
            }

            @Override
            public Double fromString(String s) {
                return null;
            }
        });
        pas.setAccessibleText(t("Angle de chaque clic"));
        pas.setTooltip(new Tooltip(t("Angle de chaque clic")));
        Label redresser = new Label(t("Redresser :"));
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
        nomReglage.setText(t("{0} :", t(type.reglage)));
        reglage.setAccessibleText(t(type.reglage));
        valeurReglage.textProperty().bind(reglage.valueProperty().map(v -> type.enDegres() ? Math.round(v.doubleValue()) + "°" : pourcent(v.doubleValue())));
    }

    private static Slider curseur(String nom) {
        Slider s = new Slider(-100, 100, 0);
        s.setBlockIncrement(10);
        s.setMinWidth(60);
        s.setAccessibleText(nom);
        s.setTooltip(new Tooltip(t("À gauche : {0} repris de la photo la plus sombre. À droite : de la plus claire.", nom.toLowerCase())));
        return s;
    }

    private static String pourcent(double v) {
        return t("{0} %", Math.round(v));
    }

    private void deformer(String nom, Slider s, String bulle, java.util.function.DoubleFunction<String> valeur) {
        Label titre = new Label();
        titre.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> nom + " " + valeur.apply(s.getValue()), s.valueProperty()));
        titre.setLabelFor(s);
        titre.setMinWidth(100);                       // la largeur du nombre ne doit pas faire bouger les curseurs
        s.setBlockIncrement(1);
        s.setMinWidth(50);
        s.setAccessibleText(nom);
        s.setTooltip(new Tooltip(t("{0}. Double-cliquez pour revenir au milieu.", bulle)));
        s.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) s.setValue(0);
        });
        HBox.setHgrow(s, Priority.ALWAYS);
        deformation.getChildren().addAll(titre, s);
    }

    /** Forme du morceau copié, d'après les quatre curseurs. */
    Tampon.Forme forme() {
        return new Tampon.Forme(Math.pow(2, Math.round(largeurCopie.getValue()) / 100.0), Math.pow(2, Math.round(hauteurCopie.getValue()) / 100.0),
                Math.round(rotationCopie.getValue()), Math.round(trapezeCopie.getValue()) / 100.0);
    }

    /** Place les quatre curseurs sur cette forme. */
    void regler(Tampon.Forme f) {
        largeurCopie.setValue(Math.round(100 * Math.log(f.largeur()) / Math.log(2)));
        hauteurCopie.setValue(Math.round(100 * Math.log(f.hauteur()) / Math.log(2)));
        rotationCopie.setValue(f.rotation());
        trapezeCopie.setValue(100 * f.trapeze());
    }

    /** Vrai tant qu'un curseur du morceau copié est tenu. */
    boolean deformationEnCours() {
        return largeurCopie.isValueChanging() || hauteurCopie.isValueChanging() || rotationCopie.isValueChanging() || trapezeCopie.isValueChanging();
    }

    /** Tons réglés par les trois curseurs. */
    Tons tons() {
        return new Tons(Math.round(clairs.getValue()) / 100.0, Math.round(moyens.getValue()) / 100.0,
                Math.round(fonces.getValue()) / 100.0);
    }

    /** Place les trois curseurs sur ces tons. */
    void regler(Tons t) {
        clairs.setValue(100 * t.clairs());
        moyens.setValue(100 * t.moyens());
        fonces.setValue(100 * t.fonces());
    }

    /** Remet les trois curseurs des tons au milieu. */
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
            croix.setTooltip(new Tooltip(t("Retirer cette photo")));
            croix.setAccessibleText(t("Retirer {0}", nom));
            croix.setOnAction(e -> retirer.accept(photo));
            CheckBox utilisee = new CheckBox();
            utilisee.getStyleClass().add("utilisee");
            utilisee.setTooltip(new Tooltip(t("Décochez pour faire le panorama sans cette photo, sans la retirer")));
            utilisee.setAccessibleText(t("Utiliser {0}", nom));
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

    /** Écrit la ligne d'état ; une erreur est mise en évidence. */
    void afficherStatut(String message, boolean erreur) {
        statut.setText(message);
        statut.getStyleClass().remove("erreur");
        if (erreur) statut.getStyleClass().add("erreur");
    }
}
