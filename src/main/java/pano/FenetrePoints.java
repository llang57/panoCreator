package pano;

import static pano.Langue.t;

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Raccorde à la main les photos que le calcul automatique n'a pas placées :
 * soit en désignant les mêmes détails sur deux photos, soit en donnant leur orientation.
 */
class FenetrePoints extends Stage {

    /** Point trouvé par le programme ; l'écart est une fraction du grand côté de la photo. */
    record Automatique(PointControle point, double ecart) {
    }

    /** Un clic est moins précis qu'un point trouvé par le programme : on lui en demande moins. */
    enum Qualite {
        ATTENTE("Pas encore appliqué"), MAUVAISE("Mauvaise"), MOYENNE("Moyenne"), BONNE("Bonne");

        private final String libelle;

        Qualite(String libelle) {
            this.libelle = libelle;
        }

        /** Qualité d'un écart. Un point posé à la main est jugé moins sévèrement : il est moins précis. */
        static Qualite de(double ecart, boolean manuel) {
            if (Double.isNaN(ecart)) return ATTENTE;
            return ecart <= (manuel ? 0.0025 : 0.0005) ? BONNE : ecart <= (manuel ? AlignementSpherique.ERREUR_SUSPECTE : 0.0015) ? MOYENNE : MAUVAISE;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /**
     * Ligne du tableau.
     *
     * @param numero celui du repère affiché sur les photos, 0 pour un point du programme
     * @param ecart  NaN tant que le point n'a pas été appliqué
     * @param pixels le même, sur la photo d'origine
     */
    record Ligne(PointControle point, int numero, Photo a, Photo b, double ecart, double pixels) {
        /** Vrai pour un point posé par l'utilisateur. */
        boolean manuel() {
            return numero > 0;
        }

        /** Qualité du point, d'après son écart. */
        Qualite qualite() {
            return Qualite.de(ecart, manuel());
        }
    }

    /** Photos dont le tableau montre les points. */
    enum Etendue {
        PAIRE("Ces deux photos"), TOUTES("Toutes les photos");

        private final String libelle;

        Etendue(String libelle) {
            this.libelle = libelle;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /** Ce que sait le dernier calcul. */
    interface Liaison {
        /** Points du programme, sauf ceux que l'utilisateur a supprimés. */
        List<Automatique> automatiques();

        /** Null si l'une des deux n'est pas placée. */
        Report.Lien calage(Photo a, Photo b);
    }

    static final int AFFICHES_MAX = 40;            // au-delà, on ne distingue plus rien
    /** En dessous, deux photos ne se raccorderaient plus : mieux vaut un point médiocre. */
    static final int GARDES_MIN = 20;

    private final ImageService images;
    private final Liaison liaison;
    private final List<PointControle> points, ecartes;
    private final Runnable recalculer;
    private final Map<String, Position> positions;       // dans le repère du calage, avant orientation de l'image
    private final Supplier<double[]> orientation;

    private List<Photo> photos = List.of();
    private Set<String> placees = Set.of();
    private Map<PointControle, Double> erreurs = Map.of();
    private List<Automatique> automatiques = List.of();
    private boolean placement = true;          // on peut donner l'orientation d'une photo : seulement en photo sphérique
    private double[] attenteA, attenteB;       // point en préparation
    private boolean proposeA, proposeB;        // vrai si ce côté est une estimation, et non un clic
    private boolean remplissage;
    private String apresCalcul = "";           // ce que l'on vient de faire, à rappeler avec le résultat

    final ComboBox<Photo> choixA = new ComboBox<>(), choixB = new ComboBox<>();
    final VueZoom vueA = new VueZoom((u, v) -> pointer(true, u, v)), vueB = new VueZoom((u, v) -> pointer(false, u, v));
    final Spinner<Double> azimut = angle(-180, 180), elevation = angle(-90, 90), roulis = angle(-180, 180);
    final Button placer = new Button(t("Placer la photo de gauche")), oublier = new Button(t("Annuler ce placement"));
    final Button appliquer = new Button(t("Appliquer"));
    final Button ajouter = new Button(t("Ajouter ce point")), abandonner = new Button(t("Abandonner"));
    final CheckBox loupe = new CheckBox(t("Loupe sous la souris"));
    final Label message = new Label();
    final CheckBox montrer = new CheckBox(t("Montrer les points trouvés par le programme"));
    final Label trouves = new Label();
    private String bilanTrouves = "";
    private List<Automatique> affiches = List.of();
    private int rangChoisi = -1;               // parmi eux, celui de la ligne choisie
    private final ObservableList<Ligne> lignes = FXCollections.observableArrayList();
    final TableView<Ligne> table = new TableView<>();
    final ChoiceBox<Etendue> etendue = new ChoiceBox<>();
    final Button supprimer = new Button(t("Supprimer la sélection")), supprimerMauvais = new Button(t("Supprimer les mauvais")),
            retablir = new Button(t("Rétablir les points supprimés"));
    private final Label bilan = new Label();
    private final VBox sansReperes = new VBox(8);
    private Ligne choisie;                     // montrée sur les photos

    /** @param points,ecartes,positions modifiés directement ; {@code orientation} donne la rotation du calage vers l'image affichée ; {@code recalculer} est appelé par « Appliquer » */
    FenetrePoints(Window parent, ImageService images, List<PointControle> points, List<PointControle> ecartes,
                  Map<String, Position> positions, Liaison liaison, Supplier<double[]> orientation, Runnable recalculer) {
        this.images = images;
        this.points = points;
        this.ecartes = ecartes;
        this.recalculer = recalculer;
        this.positions = positions;
        this.liaison = liaison;
        this.orientation = orientation;
        initOwner(parent);
        setTitle(t("Points de contrôle"));

        Label aide = new Label(t("Choisissez deux photos qui se chevauchent, puis cliquez sur un détail d'un côté. Le programme "
                + "propose le même détail de l'autre côté : ajoutez le point s'il est juste, sinon cliquez au bon "
                + "endroit. Il faut au moins 2 points par photo, 3 ou 4 bien écartés de préférence. Molette : zoom. "
                + "Glisser : déplacer."));
        aide.setWrapText(true);
        aide.setMinHeight(Region.USE_PREF_SIZE);
        HBox vues = new HBox(12, cote(choixA, vueA), cote(choixB, vueB));
        VBox haut = new VBox(10, vues);
        VBox.setVgrow(vues, Priority.ALWAYS);

        Label sansDetail = new Label(t("Photo sans aucun détail (ciel, plafond) : indiquez où elle visait."));
        HBox manuel = new HBox(8, new Label(t("Azimut")), azimut, new Label(t("Élévation")), elevation,
                new Label(t("Roulis")), roulis, placer, oublier);
        manuel.setAlignment(Pos.CENTER_LEFT);
        azimut.setTooltip(new Tooltip(t("0° au centre du panorama, positif vers la droite")));
        elevation.setTooltip(new Tooltip(t("0° à l'horizon, 90° au zénith, -90° au sol")));

        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        appliquer.getStyleClass().add("principal");
        appliquer.setMinWidth(Region.USE_PREF_SIZE);
        HBox bas = new HBox(14, message, appliquer);
        bas.setAlignment(Pos.CENTER_LEFT);

        montrer.setSelected(true);
        montrer.setMinWidth(Region.USE_PREF_SIZE);
        montrer.setOnAction(e -> marquerPoints());
        loupe.setSelected(true);
        loupe.setMinWidth(Region.USE_PREF_SIZE);
        loupe.setOnAction(e -> reglerLoupe());
        reglerLoupe();
        ajouter.setDefaultButton(true);
        ajouter.setOnAction(e -> ajouterPoint());
        abandonner.setOnAction(e -> {
            attenteA = attenteB = null;
            afficherMessage("", false);
            afficherPoints();
        });
        for (Button b : new Button[]{ajouter, abandonner}) b.setMinWidth(Region.USE_PREF_SIZE);
        trouves.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(trouves, Priority.ALWAYS);
        HBox ligneTrouves = new HBox(14, loupe, montrer, trouves, abandonner, ajouter);
        ligneTrouves.setAlignment(Pos.CENTER_LEFT);
        vueA.survol = vueB.survol = this::survoler;
        haut.getChildren().add(ligneTrouves);
        SplitPane partage = new SplitPane(haut, preparerTable());
        partage.setOrientation(Orientation.VERTICAL);
        partage.setDividerPositions(0.62);
        partage.getStyleClass().add("partage");
        VBox.setVgrow(partage, Priority.ALWAYS);
        sansReperes.getChildren().setAll(sansDetail, manuel);
        sansReperes.managedProperty().bind(sansReperes.visibleProperty());

        VBox racine = new VBox(10, aide, partage, sansReperes, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 1180, 860);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setMinWidth(900);
        setMinHeight(620);

        choixA.setOnAction(e -> photosChoisies());
        choixB.setOnAction(e -> photosChoisies());
        placer.setOnAction(e -> {
            positions.put(choixA.getValue().id(),
                    new Position(azimut.getValue(), elevation.getValue(), roulis.getValue())
                            .tournee(Rotation.transposee(orientation.get())));
            afficherPoints();
            afficherMessage(t("Placement enregistré. Cliquez sur « Appliquer » pour voir le résultat."), false);
        });
        oublier.setOnAction(e -> {
            positions.remove(choixA.getValue().id());
            afficherPoints();
        });
        appliquer.setOnAction(e -> recalculer.run());
    }

    private VBox preparerTable() {
        TableColumn<Ligne, Qualite> qualite = colonne(t("Qualité"), 150, Ligne::qualite);
        TableColumn<Ligne, Double> ecart = colonne(t("Écart (pixels)"), 110, Ligne::pixels);
        TableColumn<Ligne, String> origine = colonne(t("Origine"), 150, l -> l.manuel() ? t("À la main, point {0}", l.numero) : t("Programme"));
        TableColumn<Ligne, String> gauche = colonne(t("Photo"), 230, l -> l.a.nom()), droite = colonne(t("Photo voisine"), 230, l -> l.b.nom());
        qualite.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(Qualite q, boolean vide) {
                super.updateItem(q, vide);
                setText(vide || q == null ? null : q.toString());
                getStyleClass().removeAll("qualite-mauvaise", "qualite-moyenne", "qualite-bonne");
                if (!vide && q != null && q != Qualite.ATTENTE) getStyleClass().add("qualite-" + q.name().toLowerCase(Locale.ROOT));
            }
        });
        ecart.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(Double e, boolean vide) {
                super.updateItem(e, vide);
                setText(vide || e == null ? null : e.isNaN() ? "" : Langue.decimal(e));
            }
        });
        origine.setComparator(Comparator.comparing((String s) -> s.length()).thenComparing(Comparator.naturalOrder()));   // point 2 avant point 10
        table.getColumns().setAll(List.of(qualite, ecart, origine, gauche, droite));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        SortedList<Ligne> triees = new SortedList<>(lignes);
        triees.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(triees);
        ecart.setSortType(TableColumn.SortType.DESCENDING);
        table.getSortOrder().setAll(List.of(ecart));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setMinHeight(90);
        table.setAccessibleText(t("Points de contrôle et leur qualité"));
        Label vide = new Label(t("Aucun point entre ces photos."));
        table.setPlaceholder(vide);
        table.getSelectionModel().selectedItemProperty().addListener((o, avant, apres) -> {
            if (apres != null && !remplissage) montrer(apres);
        });
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE) supprimer.fire();
        });

        etendue.getItems().setAll(Etendue.values());
        etendue.setValue(Etendue.PAIRE);
        etendue.setOnAction(e -> remplirTable());
        supprimer.disableProperty().bind(Bindings.isEmpty(table.getSelectionModel().getSelectedItems()));
        supprimer.setOnAction(e -> {
            List<Ligne> choix = List.copyOf(table.getSelectionModel().getSelectedItems());
            supprimer(choix);
            afficherMessage(t("{0} Cliquez sur « Appliquer » pour voir le résultat.", (choix.size() == 1 ? t("1 point supprimé.") : t("{0} points supprimés.", choix.size()))), false);
        });
        supprimerMauvais.setTooltip(new Tooltip(t("Retire les points de mauvaise qualité de la liste, puis recalcule l'aperçu")));
        supprimerMauvais.setOnAction(e -> supprimerMauvais());
        retablir.setTooltip(new Tooltip(t("Rend au programme tous les points que vous lui avez retirés")));
        retablir.setOnAction(e -> {
            ecartes.clear();
            retablir.setDisable(true);
            afficherMessage(t("Les points reviendront dans la liste quand vous aurez cliqué sur « Appliquer »."), false);
        });
        Label titre = new Label(t("Points :"));
        titre.setLabelFor(etendue);
        bilan.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(bilan, Priority.ALWAYS);
        for (Region r : new Region[]{titre, etendue, supprimer, supprimerMauvais, retablir}) r.setMinWidth(Region.USE_PREF_SIZE);
        HBox outils = new HBox(10, titre, etendue, bilan, supprimer, supprimerMauvais, retablir);
        outils.setAlignment(Pos.CENTER_LEFT);
        outils.setPadding(new Insets(10, 0, 0, 0));
        VBox v = new VBox(8, outils, table);
        VBox.setVgrow(table, Priority.ALWAYS);
        return v;
    }

    private static <T> TableColumn<Ligne, T> colonne(String nom, double largeur, Function<Ligne, T> valeur) {
        TableColumn<Ligne, T> c = new TableColumn<>(nom);
        c.setCellValueFactory(l -> new ReadOnlyObjectWrapper<>(valeur.apply(l.getValue())));
        c.setPrefWidth(largeur);
        return c;
    }

    /** Toutes les lignes, dans l'ordre des photos. */
    private List<Ligne> toutesLesLignes() {
        Map<String, Photo> parId = new HashMap<>();
        for (Photo p : photos) parId.put(p.id(), p);
        List<Ligne> toutes = new ArrayList<>();
        Map<Set<String>, Integer> numeros = new HashMap<>();
        for (PointControle p : points)
            if (parId.containsKey(p.photoA()) && parId.containsKey(p.photoB()))
                ajouterLigne(toutes, p, numeros.merge(Set.of(p.photoA(), p.photoB()), 1, Integer::sum), erreurs.getOrDefault(p, Double.NaN), parId);
        for (Automatique p : automatiques)
            if (parId.containsKey(p.point.photoA()) && parId.containsKey(p.point.photoB())) ajouterLigne(toutes, p.point, 0, p.ecart, parId);
        return toutes;
    }

    private static void ajouterLigne(List<Ligne> lignes, PointControle p, int numero, double ecart, Map<String, Photo> parId) {
        Photo a = parId.get(p.photoA()), b = parId.get(p.photoB());
        lignes.add(new Ligne(p, numero, a, b, ecart, ecart * Math.max(a.largeur(), a.hauteur())));
    }

    private void remplirTable() {
        Photo a = choixA.getValue(), b = choixB.getValue();
        List<Ligne> toutes = toutesLesLignes();
        if (etendue.getValue() == Etendue.PAIRE)
            toutes = a == null || b == null || a == b ? List.of() : toutes.stream().filter(l -> l.point.concerne(a.id(), b.id())).toList();
        choisie = null;
        lignes.setAll(toutes);
        int mauvais = (int) toutes.stream().filter(l -> l.qualite() == Qualite.MAUVAISE).count();
        bilan.setText(toutes.isEmpty() ? "" : (toutes.size() == 1 ? t("1 point") : t("{0} points", toutes.size()))
                + (mauvais == 0 ? t(", aucun mauvais") : t(", dont {0} mauvais", mauvais)));
        supprimerMauvais.setDisable(mauvais == 0);
        retablir.setDisable(ecartes.isEmpty());
    }

    /** Montre le point sur ses deux photos, sous les deux loupes. */
    private void montrer(Ligne l) {
        attenteA = attenteB = null;
        if (choixA.getValue() == null || choixB.getValue() == null || !l.point.concerne(choixA.getValue().id(), choixB.getValue().id())) {
            remplissage = true;                    // le tableau doit garder sa sélection
            choixA.setValue(l.a);
            choixB.setValue(l.b);
            remplissage = false;
            afficherPhotos();
        }
        choisie = l;
        marquerPoints();
        double[] a = l.point.sur(choixA.getValue().id()), b = l.point.sur(choixB.getValue().id());
        vueA.rendreVisible(a[0], a[1]);
        vueB.rendreVisible(b[0], b[1]);
    }

    private void supprimer(List<Ligne> choix) {
        Set<PointControle> retires = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Ligne l : choix) {
            retires.add(l.point);
            if (!l.manuel()) ecartes.add(l.point);
        }
        points.removeIf(retires::contains);
        automatiques = automatiques.stream().filter(p -> !retires.contains(p.point)).toList();
        table.getSelectionModel().clearSelection();
        afficherPoints();
    }

    /** Supprime les mauvais points de la liste affichée, puis recalcule. */
    private void supprimerMauvais() {
        List<Ligne> mauvais = mauvais(List.copyOf(lignes));
        int gardes = (int) lignes.stream().filter(l -> l.qualite() == Qualite.MAUVAISE).count() - mauvais.size();
        String reste = gardes == 0 ? "" : gardes == 1 ? t(" 1 a été gardé : sans lui, des photos risqueraient de ne plus se raccorder.")
                : t(" {0} ont été gardés : sans eux, des photos risqueraient de ne plus se raccorder.", gardes);
        if (mauvais.isEmpty()) {
            afficherMessage(t("Aucun point supprimé.{0}", reste), false);
            return;
        }
        supprimer(mauvais);
        apresCalcul = (mauvais.size() == 1 ? t("1 mauvais point supprimé.") : t("{0} mauvais points supprimés.", mauvais.size())) + reste + " ";
        recalculer.run();
    }

    /** Points à supprimer : les mauvais, sauf entre deux photos qui n'en garderaient pas assez pour tenir ensemble. */
    static List<Ligne> mauvais(List<Ligne> lignes) {
        Map<Set<String>, Integer> restants = new HashMap<>();
        for (Ligne l : lignes)
            if (!l.manuel() && l.qualite() != Qualite.MAUVAISE) restants.merge(Set.of(l.point.photoA(), l.point.photoB()), 1, Integer::sum);
        return lignes.stream().filter(l -> l.qualite() == Qualite.MAUVAISE
                && (l.manuel() || restants.getOrDefault(Set.of(l.point.photoA(), l.point.photoB()), 0) >= GARDES_MIN)).toList();
    }

    private static Spinner<Double> angle(double min, double max) {
        Spinner<Double> s = new Spinner<>(min, max, 0, 5);
        s.setEditable(true);
        s.setPrefWidth(90);
        // Prend en compte une valeur tapée sans valider par Entrée ; ignore une saisie invalide.
        s.focusedProperty().addListener((o, avant, apres) -> {
            if (apres) return;
            try {
                s.commitValue();
            } catch (RuntimeException e) {
                s.cancelEdit();
            }
        });
        return s;
    }

    private VBox cote(ComboBox<Photo> choix, VueZoom vue) {
        choix.setMaxWidth(Double.MAX_VALUE);
        choix.setConverter(new StringConverter<>() {
            @Override
            public String toString(Photo p) {
                return p == null ? "" : p.nom() + (placees.contains(p.id()) ? "" : t("  (non placée)"));
            }

            @Override
            public Photo fromString(String s) {
                return null;
            }
        });
        VBox v = new VBox(6, choix, vue);
        VBox.setVgrow(vue, Priority.ALWAYS);
        HBox.setHgrow(v, Priority.ALWAYS);
        v.setPrefWidth(500);
        return v;
    }

    /**
     * Met à jour la fenêtre après un calcul ou une modification de la liste des photos.
     *
     * @param placement faux si le panorama n'accepte pas de photo placée d'après son orientation
     */
    void actualiser(List<Photo> nouvelles, Set<String> placees, Map<PointControle, Double> erreurs, boolean placement) {
        boolean memesPhotos = photos.equals(nouvelles);
        Photo a = choixA.getValue(), b = choixB.getValue();
        this.photos = List.copyOf(nouvelles);
        this.placees = placees;
        this.erreurs = erreurs;
        this.placement = placement;
        automatiques = liaison.automatiques();
        remplissage = true;
        choixA.getItems().setAll(photos);
        choixB.getItems().setAll(photos);
        if (a == null || !photos.contains(a))
            a = photos.stream().filter(p -> !placees.contains(p.id())).findFirst().orElse(photos.getFirst());
        if (b == null || !photos.contains(b) || b == a) b = voisine(a);
        choixA.setValue(a);
        choixB.setValue(b);
        remplissage = false;
        if (memesPhotos && a == montreeA && b == montreeB) afficherPoints();       // garde le zoom et le point en préparation
        else photosChoisies();
    }

    /** Photo déjà placée la plus proche dans l'ordre des fichiers : souvent la prise de vue voisine. */
    private Photo voisine(Photo a) {
        int i = photos.indexOf(a);
        return photos.stream().filter(p -> p != a)
                .min(Comparator.comparing((Photo p) -> !placees.contains(p.id()))
                        .thenComparing(p -> Math.abs(photos.indexOf(p) - i))).orElse(null);
    }

    private Photo montreeA, montreeB;

    private void photosChoisies() {
        if (remplissage) return;
        attenteA = attenteB = null;
        afficherPhotos();
        afficherPoints();
    }

    private void afficherPhotos() {
        Photo a = choixA.getValue(), b = choixB.getValue();
        montreeA = a;
        montreeB = b;
        vueA.afficher(a == null ? null : images.versImage(a.reduite()));
        vueB.afficher(b == null ? null : images.versImage(b.reduite()));
        Position p = a == null || !positions.containsKey(a.id()) ? null : positions.get(a.id()).tournee(orientation.get());
        azimut.getValueFactory().setValue(p == null ? 0 : arrondi(p.azimut()));
        elevation.getValueFactory().setValue(p == null ? 0 : arrondi(p.elevation()));
        roulis.getValueFactory().setValue(p == null ? 0 : arrondi(p.roulis()));
    }

    private static double arrondi(double degres) {
        return Math.round(degres * 10) / 10.0;
    }

    private void pointer(boolean gauche, double u, double v) {
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null || a == b) {
            afficherMessage(t("Choisissez deux photos différentes."), true);
            return;
        }
        boolean autreClique = gauche ? attenteB != null && !proposeB : attenteA != null && !proposeA;
        if (gauche) attenteA = new double[]{u, v};
        else attenteB = new double[]{u, v};
        if (autreClique) {
            ajouterPoint();
            return;
        }
        proposer(gauche, a, b);
        choisie = null;
        table.getSelectionModel().clearSelection();
        marquerPoints();
    }

    /** Place de l'autre côté le point estimé, à confirmer ou à corriger d'un clic. */
    private void proposer(boolean gauche, Photo a, Photo b) {
        Photo source = gauche ? a : b, cible = gauche ? b : a;
        double[] clic = gauche ? attenteA : attenteB;
        String cote = gauche ? t("à droite") : t("à gauche");
        Report.Lien lien = liaison.calage(source, cible);
        boolean calee = lien != null;
        if (!calee) lien = Report.parPoints(points.stream().filter(p -> p.concerne(source.id(), cible.id())).map(p -> {
            double[] s = p.sur(source.id()), c = p.sur(cible.id());
            return new double[]{s[0], s[1], c[0], c[1]};
        }).toList());
        Report.Estimation e = lien == null ? null : Report.estimer(lien, source.reduite(), cible.reduite(), clic[0], clic[1]);
        double[] estime = e == null ? null : new double[]{e.u(), e.v()};
        if (gauche) attenteB = estime;
        else attenteA = estime;
        proposeA = !gauche;
        proposeB = gauche;
        if (e != null) {
            (gauche ? vueB : vueA).rendreVisible(e.u(), e.v());
            afficherMessage(e.reconnu() ? t("Détail retrouvé {0}. S'il est juste, cliquez sur « Ajouter ce point » ; sinon, cliquez au bon endroit.", cote)
                    : t("Position approximative {0} : vérifiez-la, et cliquez au bon endroit si besoin.", cote), false);
        } else afficherMessage(calee ? t("Ce détail ne semble pas visible {0}. S'il l'est, cliquez dessus ; sinon, choisissez-en un autre.", cote)
                : t("Cliquez maintenant sur le même détail {0}.", cote), false);
    }

    private void ajouterPoint() {
        if (attenteA == null || attenteB == null) return;
        points.add(new PointControle(choixA.getValue().id(), attenteA[0], attenteA[1], choixB.getValue().id(), attenteB[0], attenteB[1]));
        attenteA = attenteB = null;
        afficherMessage(t("Point ajouté. Cliquez sur « Appliquer » quand vous avez terminé."), false);
        afficherPoints();
    }

    private void reglerLoupe() {
        vueA.activerLoupe(loupe.isSelected());
        vueB.activerLoupe(loupe.isSelected());
    }

    private void afficherPoints() {
        remplissage = true;
        remplirTable();
        remplissage = false;
        marquerPoints();
    }

    /** Dessine les points sur les deux photos, sans toucher au tableau. */
    private void marquerPoints() {
        vueA.effacerReperes();
        vueB.effacerReperes();
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null) return;
        marquerAutomatiques(a, b);
        int n = 0;
        for (PointControle p : points) {
            if (!p.concerne(a.id(), b.id()) || a == b) continue;
            String numero = String.valueOf(++n);
            double[] sa = p.sur(a.id()), sb = p.sur(b.id());
            vueA.ajouterRepere(sa[0], sa[1], numero, false);
            vueB.ajouterRepere(sb[0], sb[1], numero, false);
        }
        if (attenteA != null) vueA.ajouterRepere(attenteA[0], attenteA[1], "?", true);
        if (attenteB != null) vueB.ajouterRepere(attenteB[0], attenteB[1], "?", true);
        // Les deux loupes côte à côte permettent de comparer avant d'ajouter ou de supprimer.
        boolean enAttente = attenteA != null || attenteB != null;
        vueA.epingler(enAttente || choisie == null ? attenteA : choisie.point.sur(a.id()));
        vueB.epingler(enAttente || choisie == null ? attenteB : choisie.point.sur(b.id()));
        ajouter.setVisible(attenteA != null && attenteB != null);
        abandonner.setVisible(enAttente);
        oublier.setDisable(!positions.containsKey(a.id()));
        placer.setDisable(placees.contains(a.id()) && !positions.containsKey(a.id()));
        sansReperes.setVisible(placement);
        survoler(-1);
    }

    /** Chaque point a la même couleur des deux côtés. */
    private void marquerAutomatiques(Photo a, Photo b) {
        List<Automatique> tous = a == b ? List.of() : automatiques.stream().filter(p -> p.point.concerne(a.id(), b.id())).toList();
        affiches = new ArrayList<>(montrer.isSelected() ? repartir(tous, AFFICHES_MAX) : List.of());
        rangChoisi = -1;
        if (choisie != null && !choisie.manuel()) {
            rangChoisi = IntStream.range(0, affiches.size()).filter(i -> affiches.get(i).point == choisie.point).findFirst().orElse(affiches.size());
            if (rangChoisi == affiches.size()) affiches.add(new Automatique(choisie.point, choisie.ecart));
        }
        for (int i = 0; i < affiches.size(); i++) {
            Color couleur = Color.hsb(i * 137.508 % 360, 0.85, 1);      // angle d'or : deux points de suite contrastent
            double[] sa = affiches.get(i).point.sur(a.id()), sb = affiches.get(i).point.sur(b.id());
            vueA.ajouterPastille(sa[0], sa[1], couleur);
            vueB.ajouterPastille(sb[0], sb[1], couleur);
        }
        bilanTrouves = a == b ? "" : tous.isEmpty() ? t("Aucun entre ces deux photos.")
                : (tous.size() == 1 ? t("1 trouvé entre ces deux photos") : t("{0} trouvés entre ces deux photos", tous.size()))
                + (affiches.isEmpty() || affiches.size() == tous.size() ? "." : t(", dont {0} affichés.", affiches.size()));
    }

    private void survoler(int rang) {
        vueA.souligner(rang < 0 ? rangChoisi : rang);
        vueB.souligner(rang < 0 ? rangChoisi : rang);
        trouves.setText(rang < 0 || rang >= affiches.size() ? bilanTrouves : t("Écart de ce point : {0} px", Math.round(affiches.get(rang).ecart * Math.max(choixA.getValue().largeur(), choixA.getValue().hauteur()))));
    }

    /** Garde {@code n} points aussi écartés que possible, pour montrer toute la zone commune et non son coin le plus détaillé. */
    static List<Automatique> repartir(List<Automatique> tous, int n) {
        if (tous.size() <= n) return tous;
        double[] distance = new double[tous.size()];
        Arrays.fill(distance, Double.MAX_VALUE);
        List<Automatique> gardes = new ArrayList<>();
        int choix = 0;
        while (gardes.size() < n) {
            Automatique p = tous.get(choix);
            gardes.add(p);
            int loin = 0;
            for (int i = 0; i < distance.length; i++) {
                PointControle q = tous.get(i).point;
                distance[i] = Math.min(distance[i], Math.hypot(q.ua() - p.point.ua(), q.va() - p.point.va()));
                if (distance[i] > distance[loin]) loin = i;
            }
            choix = loin;
        }
        return gardes;
    }

    /** Résultat d'un calcul, précédé de ce qui l'a demandé. */
    void afficherResultat(String texte, boolean erreur) {
        afficherMessage(apresCalcul + texte, erreur);
        apresCalcul = "";
    }

    /** Écrit un message au bas de la fenêtre. */
    void afficherMessage(String texte, boolean erreur) {
        message.setText(texte);
        message.getStyleClass().remove("erreur");
        if (erreur) message.getStyleClass().add("erreur");
    }
}
