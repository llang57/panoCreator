package pano;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.*;
import java.util.function.Supplier;

/**
 * Raccorde à la main les photos que le calcul automatique n'a pas placées :
 * soit en désignant les mêmes détails sur deux photos, soit en donnant leur orientation.
 */
class FenetrePoints extends Stage {

    /** Point trouvé par le programme : {u, v} sur la photo de gauche, puis sur celle de droite, et écart en fraction du grand côté. */
    record Automatique(double[] a, double[] b, double ecart) {
    }

    /** Ce que le dernier calcul sait de deux photos. */
    interface Liaison {
        List<Automatique> points(String a, String b);

        /** Null si l'une des deux n'est pas placée. */
        Report.Lien calage(Photo a, Photo b);
    }

    static final int AFFICHES_MAX = 40;            // au-delà, on ne distingue plus rien

    private final ImageService images;
    private final Liaison liaison;
    private final List<PointControle> points;
    private final Map<String, Position> positions;       // dans le repère du calage, avant orientation de l'image
    private final Supplier<double[]> orientation;

    private List<Photo> photos = List.of();
    private Set<String> placees = Set.of();
    private Map<PointControle, Double> erreurs = Map.of();
    private double[] attenteA, attenteB;       // point en préparation
    private boolean proposeA, proposeB;        // vrai si ce côté est une estimation, et non un clic
    private boolean remplissage;

    final ComboBox<Photo> choixA = new ComboBox<>(), choixB = new ComboBox<>();
    final VueZoom vueA = new VueZoom((u, v) -> pointer(true, u, v)), vueB = new VueZoom((u, v) -> pointer(false, u, v));
    final Spinner<Double> azimut = angle(-180, 180), elevation = angle(-90, 90), roulis = angle(-180, 180);
    final Button placer = new Button("Placer la photo de gauche"), oublier = new Button("Annuler ce placement");
    final Button appliquer = new Button("Appliquer");
    final Button ajouter = new Button("Ajouter ce point"), abandonner = new Button("Abandonner");
    final CheckBox loupe = new CheckBox("Loupe sous la souris");
    final Label message = new Label();
    final CheckBox montrer = new CheckBox("Montrer les points trouvés par le programme");
    final Label trouves = new Label();
    private String bilanTrouves = "";
    private List<Automatique> affiches = List.of();
    private final VBox liste = new VBox(4);

    /** @param points,positions modifiés directement ; {@code orientation} donne la rotation du calage vers l'image affichée ; {@code recalculer} est appelé par « Appliquer » */
    FenetrePoints(Window parent, ImageService images, List<PointControle> points,
                  Map<String, Position> positions, Liaison liaison, Supplier<double[]> orientation, Runnable recalculer) {
        this.images = images;
        this.points = points;
        this.positions = positions;
        this.liaison = liaison;
        this.orientation = orientation;
        initOwner(parent);
        setTitle("Points de contrôle");

        Label aide = new Label("Choisissez deux photos qui se chevauchent, puis cliquez sur un détail d'un côté. Le programme propose le même détail "
                + "de l'autre côté : ajoutez le point s'il est juste, sinon cliquez au bon endroit. Il faut au moins 2 points par photo, 3 ou 4 bien écartés de préférence. Molette : zoom. Glisser : déplacer.");
        aide.setWrapText(true);
        aide.setMinHeight(Region.USE_PREF_SIZE);
        HBox vues = new HBox(12, cote(choixA, vueA), cote(choixB, vueB));
        VBox.setVgrow(vues, Priority.ALWAYS);

        ScrollPane defilement = new ScrollPane(liste);
        defilement.setFitToWidth(true);
        defilement.setPrefHeight(120);
        defilement.setMinHeight(120);
        defilement.getStyleClass().add("bande");

        Label sansDetail = new Label("Photo sans aucun détail (ciel, plafond) : indiquez où elle visait.");
        HBox manuel = new HBox(8, new Label("Azimut"), azimut, new Label("Élévation"), elevation,
                new Label("Roulis"), roulis, placer, oublier);
        manuel.setAlignment(Pos.CENTER_LEFT);
        azimut.setTooltip(new Tooltip("0° au centre du panorama, positif vers la droite"));
        elevation.setTooltip(new Tooltip("0° à l'horizon, 90° au zénith, -90° au sol"));

        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        appliquer.getStyleClass().add("principal");
        appliquer.setMinWidth(Region.USE_PREF_SIZE);
        HBox bas = new HBox(14, message, appliquer);
        bas.setAlignment(Pos.CENTER_LEFT);

        montrer.setSelected(true);
        montrer.setMinWidth(Region.USE_PREF_SIZE);
        montrer.setOnAction(e -> afficherPoints());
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

        VBox racine = new VBox(10, aide, vues, ligneTrouves, defilement, sansDetail, manuel, bas);
        racine.getStyleClass().add("fenetre");
        Scene scene = new Scene(racine, 1180, 820);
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
            afficherMessage("Placement enregistré. Cliquez sur « Appliquer » pour voir le résultat.", false);
        });
        oublier.setOnAction(e -> {
            positions.remove(choixA.getValue().id());
            afficherPoints();
        });
        appliquer.setOnAction(e -> recalculer.run());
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
                return p == null ? "" : p.nom() + (placees.contains(p.id()) ? "" : "  (non placée)");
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

    /** Met à jour la fenêtre après un calcul ou une modification de la liste des photos. */
    void actualiser(List<Photo> nouvelles, Set<String> placees, Map<PointControle, Double> erreurs) {
        Photo a = choixA.getValue(), b = choixB.getValue();
        this.photos = List.copyOf(nouvelles);
        this.placees = placees;
        this.erreurs = erreurs;
        remplissage = true;
        choixA.getItems().setAll(photos);
        choixB.getItems().setAll(photos);
        if (a == null || !photos.contains(a))
            a = photos.stream().filter(p -> !placees.contains(p.id())).findFirst().orElse(photos.getFirst());
        if (b == null || !photos.contains(b) || b == a) b = voisine(a);
        choixA.setValue(a);
        choixB.setValue(b);
        remplissage = false;
        photosChoisies();
    }

    /** Photo déjà placée la plus proche dans l'ordre des fichiers : souvent la prise de vue voisine. */
    private Photo voisine(Photo a) {
        int i = photos.indexOf(a);
        return photos.stream().filter(p -> p != a)
                .min(Comparator.comparing((Photo p) -> !placees.contains(p.id()))
                        .thenComparing(p -> Math.abs(photos.indexOf(p) - i))).orElse(null);
    }

    private void photosChoisies() {
        if (remplissage) return;
        attenteA = attenteB = null;
        Photo a = choixA.getValue(), b = choixB.getValue();
        vueA.afficher(a == null ? null : images.versImage(a.reduite()));
        vueB.afficher(b == null ? null : images.versImage(b.reduite()));
        Position p = a == null || !positions.containsKey(a.id()) ? null : positions.get(a.id()).tournee(orientation.get());
        azimut.getValueFactory().setValue(p == null ? 0 : arrondi(p.azimut()));
        elevation.getValueFactory().setValue(p == null ? 0 : arrondi(p.elevation()));
        roulis.getValueFactory().setValue(p == null ? 0 : arrondi(p.roulis()));
        afficherPoints();
    }

    private static double arrondi(double degres) {
        return Math.round(degres * 10) / 10.0;
    }

    private void pointer(boolean gauche, double u, double v) {
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null || a == b) {
            afficherMessage("Choisissez deux photos différentes.", true);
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
        afficherPoints();
    }

    /** Place de l'autre côté le point estimé, à confirmer ou à corriger d'un clic. */
    private void proposer(boolean gauche, Photo a, Photo b) {
        Photo source = gauche ? a : b, cible = gauche ? b : a;
        double[] clic = gauche ? attenteA : attenteB;
        String cote = gauche ? "à droite" : "à gauche";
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
            afficherMessage(e.reconnu() ? "Détail retrouvé " + cote + ". S'il est juste, cliquez sur « Ajouter ce point » ; sinon, cliquez au bon endroit."
                    : "Position approximative " + cote + " : vérifiez-la, et cliquez au bon endroit si besoin.", false);
        } else afficherMessage(calee ? "Ce détail ne semble pas visible " + cote + ". S'il l'est, cliquez dessus ; sinon, choisissez-en un autre."
                : "Cliquez maintenant sur le même détail " + cote + ".", false);
    }

    private void ajouterPoint() {
        if (attenteA == null || attenteB == null) return;
        points.add(new PointControle(choixA.getValue().id(), attenteA[0], attenteA[1], choixB.getValue().id(), attenteB[0], attenteB[1]));
        attenteA = attenteB = null;
        afficherMessage("Point ajouté. Cliquez sur « Appliquer » quand vous avez terminé.", false);
        afficherPoints();
    }

    private void reglerLoupe() {
        vueA.activerLoupe(loupe.isSelected());
        vueB.activerLoupe(loupe.isSelected());
    }

    private void afficherPoints() {
        vueA.effacerReperes();
        vueB.effacerReperes();
        liste.getChildren().clear();
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null) return;
        afficherAutomatiques(a, b);
        int n = 0;
        for (PointControle p : List.copyOf(points)) {
            if (!p.concerne(a.id(), b.id()) || a == b) continue;
            String numero = String.valueOf(++n);
            double[] sa = p.sur(a.id()), sb = p.sur(b.id());
            vueA.ajouterRepere(sa[0], sa[1], numero, false);
            vueB.ajouterRepere(sb[0], sb[1], numero, false);
            Double erreur = erreurs.get(p);
            double pixels = erreur == null ? 0 : erreur * Math.max(a.largeur(), a.hauteur());
            boolean suspect = erreur != null && erreur > AlignementSpherique.ERREUR_SUSPECTE;
            Label texte = new Label("Point " + numero + (erreur == null ? " : pas encore appliqué"
                    : " : écart de " + Math.round(pixels) + " px" + (suspect ? ", à vérifier" : "")));
            if (suspect) texte.getStyleClass().add("erreur");
            Button supprimer = new Button("Supprimer");
            supprimer.setOnAction(e -> {
                points.remove(p);
                afficherPoints();
            });
            HBox ligne = new HBox(10, supprimer, texte);
            ligne.setAlignment(Pos.CENTER_LEFT);
            liste.getChildren().add(ligne);
        }
        if (n == 0) liste.getChildren().add(new Label("Aucun point ajouté à la main entre ces deux photos."));
        if (attenteA != null) vueA.ajouterRepere(attenteA[0], attenteA[1], "?", true);
        if (attenteB != null) vueB.ajouterRepere(attenteB[0], attenteB[1], "?", true);
        // Les deux loupes côte à côte permettent de comparer avant d'ajouter.
        vueA.epingler(attenteA);
        vueB.epingler(attenteB);
        ajouter.setVisible(attenteA != null && attenteB != null);
        abandonner.setVisible(attenteA != null || attenteB != null);
        oublier.setDisable(!positions.containsKey(a.id()));
        placer.setDisable(placees.contains(a.id()) && !positions.containsKey(a.id()));
    }

    /** Chaque point a la même couleur des deux côtés. */
    private void afficherAutomatiques(Photo a, Photo b) {
        List<Automatique> tous = a == b ? List.of() : liaison.points(a.id(), b.id());
        affiches = montrer.isSelected() ? repartir(tous, AFFICHES_MAX) : List.of();
        for (int i = 0; i < affiches.size(); i++) {
            Color couleur = Color.hsb(i * 137.508 % 360, 0.85, 1);      // angle d'or : deux points de suite contrastent
            Automatique p = affiches.get(i);
            vueA.ajouterPastille(p.a[0], p.a[1], couleur);
            vueB.ajouterPastille(p.b[0], p.b[1], couleur);
        }
        bilanTrouves = a == b ? "" : tous.isEmpty() ? "Aucun entre ces deux photos."
                : tous.size() + (tous.size() == 1 ? " trouvé" : " trouvés") + " entre ces deux photos"
                + (affiches.isEmpty() || affiches.size() == tous.size() ? "." : ", dont " + affiches.size() + " affichés.");
        trouves.setText(bilanTrouves);
    }

    private void survoler(int rang) {
        vueA.souligner(rang);
        vueB.souligner(rang);
        trouves.setText(rang < 0 || rang >= affiches.size() ? bilanTrouves : "Écart de ce point : "
                + Math.round(affiches.get(rang).ecart * Math.max(choixA.getValue().largeur(), choixA.getValue().hauteur())) + " px");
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
                double[] q = tous.get(i).a;
                distance[i] = Math.min(distance[i], Math.hypot(q[0] - p.a[0], q[1] - p.a[1]));
                if (distance[i] > distance[loin]) loin = i;
            }
            choix = loin;
        }
        return gardes;
    }

    void afficherMessage(String texte, boolean erreur) {
        message.setText(texte);
        message.getStyleClass().remove("erreur");
        if (erreur) message.getStyleClass().add("erreur");
    }
}
