package pano;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.StringConverter;

import java.util.*;
import java.util.function.Consumer;

/**
 * Raccorde à la main les photos que le calcul automatique n'a pas placées :
 * soit en désignant les mêmes détails sur deux photos, soit en donnant leur orientation.
 */
class FenetrePoints extends Stage {

    private final ImageService images;
    private final List<PointControle> points;
    private final Map<String, Position> positions;

    private List<Photo> photos = List.of();
    private Set<String> placees = Set.of();
    private Map<PointControle, Double> erreurs = Map.of();
    private double[] attenteA, attenteB;       // point cliqué d'un seul côté
    private boolean remplissage;

    final ComboBox<Photo> choixA = new ComboBox<>(), choixB = new ComboBox<>();
    final VueZoom vueA = new VueZoom((u, v) -> pointer(true, u, v)), vueB = new VueZoom((u, v) -> pointer(false, u, v));
    final Spinner<Double> azimut = angle(-180, 180), elevation = angle(-90, 90), roulis = angle(-180, 180);
    final Spinner<Double> lacet = angle(-180, 180), tangage = angle(-90, 90), bascule = angle(-180, 180);
    private final Button orienter = new Button("Orienter");
    final Button placer = new Button("Placer la photo de gauche"), oublier = new Button("Annuler ce placement");
    final Button appliquer = new Button("Appliquer");
    final Label message = new Label();
    private final VBox liste = new VBox(4);

    /** @param points,positions modifiés directement ; {@code orientation} reçoit la rotation du panorama entier ; {@code recalculer} est appelé par « Appliquer » */
    FenetrePoints(Window parent, ImageService images, List<PointControle> points,
                  Map<String, Position> positions, Consumer<Position> orientation, Runnable recalculer) {
        this.images = images;
        this.points = points;
        this.positions = positions;
        initOwner(parent);
        setTitle("Points de contrôle");

        Label aide = new Label("Choisissez deux photos qui se chevauchent, puis cliquez sur le même détail à gauche et à droite. "
                + "Il faut au moins 2 points par photo, 3 ou 4 bien écartés de préférence. Molette : zoom. Glisser : déplacer.");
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

        // Utile quand l'horizon trouvé est faux, par exemple si le capteur est monté tourné dans la caméra.
        HBox ensemble = new HBox(8, new Label("Panorama entier : tourner de"), lacet, new Label("Pencher de"), tangage,
                new Label("Incliner de"), bascule, orienter);
        ensemble.setAlignment(Pos.CENTER_LEFT);
        orienter.setOnAction(e -> {
            orientation.accept(new Position(lacet.getValue(), tangage.getValue(), bascule.getValue()));
            recalculer.run();
        });

        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        appliquer.getStyleClass().add("principal");
        appliquer.setMinWidth(Region.USE_PREF_SIZE);
        HBox bas = new HBox(14, message, appliquer);
        bas.setAlignment(Pos.CENTER_LEFT);

        VBox racine = new VBox(10, aide, vues, defilement, sansDetail, manuel, ensemble, bas);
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
                    new Position(azimut.getValue(), elevation.getValue(), roulis.getValue()));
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
        Position p = a == null ? null : positions.get(a.id());
        azimut.getValueFactory().setValue(p == null ? 0 : p.azimut());
        elevation.getValueFactory().setValue(p == null ? 0 : p.elevation());
        roulis.getValueFactory().setValue(p == null ? 0 : p.roulis());
        afficherPoints();
    }

    private void pointer(boolean gauche, double u, double v) {
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null || a == b) {
            afficherMessage("Choisissez deux photos différentes.", true);
            return;
        }
        if (gauche) attenteA = new double[]{u, v};
        else attenteB = new double[]{u, v};
        if (attenteA != null && attenteB != null) {
            points.add(new PointControle(a.id(), attenteA[0], attenteA[1], b.id(), attenteB[0], attenteB[1]));
            attenteA = attenteB = null;
            afficherMessage("Point ajouté. Cliquez sur « Appliquer » quand vous avez terminé.", false);
        } else afficherMessage("Cliquez maintenant sur le même détail " + (gauche ? "à droite." : "à gauche."), false);
        afficherPoints();
    }

    private void afficherPoints() {
        vueA.effacerReperes();
        vueB.effacerReperes();
        liste.getChildren().clear();
        Photo a = choixA.getValue(), b = choixB.getValue();
        if (a == null || b == null) return;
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
        if (n == 0) liste.getChildren().add(new Label("Aucun point entre ces deux photos."));
        if (attenteA != null) vueA.ajouterRepere(attenteA[0], attenteA[1], "?", true);
        if (attenteB != null) vueB.ajouterRepere(attenteB[0], attenteB[1], "?", true);
        oublier.setDisable(!positions.containsKey(a.id()));
        placer.setDisable(placees.contains(a.id()) && !positions.containsKey(a.id()));
    }

    void afficherMessage(String texte, boolean erreur) {
        message.setText(texte);
        message.getStyleClass().remove("erreur");
        if (erreur) message.getStyleClass().add("erreur");
    }
}
