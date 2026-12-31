package pano;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Cursor;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.shape.Line;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.Polyline;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Aperçu du panorama, zoomable, avec les traits du centre et de l'horizon pendant le choix du centre. */
class VueApercu extends VueZoom {

    /** Vrai pendant le choix du centre. */
    final BooleanProperty visee = new SimpleBooleanProperty();
    private final ReadOnlyObjectWrapper<Image> image = new ReadOnlyObjectWrapper<>();
    private final Line vertical = new Line(), horizontal = new Line();
    private double finesse = 1;

    /** Vrai quand la souris fait tourner le panorama au lieu de déplacer l'image agrandie. */
    final BooleanProperty tournant = new SimpleBooleanProperty();

    /** Vrai quand la souris trace une ligne le long d'un mur. */
    final BooleanProperty tracant = new SimpleBooleanProperty();
    /** Reçoit les deux bouts de la ligne tracée, dans l'image, de 0 à 1. */
    BiConsumer<double[], double[]> ligne = (a, b) -> { };
    private final Line tracee = new Line();
    private boolean enTrace;

    /** Vrai quand la souris entoure un défaut. */
    final BooleanProperty entourant = new SimpleBooleanProperty();
    /** Reçoit le tour dessiné, dans l'image, de 0 à 1. */
    Consumer<List<double[]>> boucle = points -> { };
    private final Polyline tour = new Polyline();
    private boolean enTour;
    private final Path zone = new Path(), origine = new Path();
    private List<double[]> tourZone = List.of(), tourOrigine = List.of();

    /** Suit un déplacement de l'image à la souris. */
    interface Glissement {
        /** @param a position de départ dans l'image, de 0 à 1 ; {@code b} : position actuelle */
        void glisser(double[] a, double[] b, Pivot.Geste geste, boolean fini);
    }

    Glissement glissement = (a, b, geste, fini) -> { };
    private final ImageView simulation = new ImageView();
    private double departX, departY;
    private boolean saisi;
    private Pivot.Geste geste;                  // connu dès que la souris a assez bougé

    /** @param pointer reçoit la position du clic dans l'image, de 0 à 1 */
    VueApercu(BiConsumer<Double, Double> pointer) {
        this(pointer, new Image[1]);
    }

    private VueApercu(BiConsumer<Double, Double> pointer, Image[] courante) {
        super((u, v) -> {
            double l = courante[0].getWidth(), h = courante[0].getHeight(), cote = Math.max(l, h);
            pointer.accept(u * cote / l + 0.5, v * cote / h + 0.5);
        });
        image.addListener((o, avant, apres) -> courante[0] = apres);
        getStyleClass().remove("vue-zoom");
        setMinSize(0, 0);
        marge = 12;
        simulation.setMouseTransparent(true);
        getChildren().add(simulation);
        preparerGestes();
        for (Line trait : new Line[]{vertical, horizontal}) {
            trait.getStyleClass().add("axe");
            trait.setMouseTransparent(true);
            trait.visibleProperty().bind(visee.or(tournant));
            getChildren().add(trait);
        }
        tracee.getStyleClass().add("tracee");
        tracee.setMouseTransparent(true);
        tracee.setVisible(false);
        getChildren().add(tracee);
        tour.getStyleClass().add("tracee");
        zone.getStyleClass().add("zone");
        origine.getStyleClass().add("origine");
        for (var forme : new javafx.scene.shape.Shape[]{zone, origine, tour}) {
            forme.setMouseTransparent(true);
            forme.setManaged(false);
            getChildren().add(forme);
        }
        visibleProperty().bind(image.isNotNull());      // laisse passer les clics vers l'invite
        cursorProperty().bind(javafx.beans.binding.Bindings.createObjectBinding(
                () -> tournant.get() ? Cursor.MOVE : visee.get() || tracant.get() || entourant.get() ? Cursor.CROSSHAIR : entiereProperty().get() ? Cursor.DEFAULT : Cursor.OPEN_HAND, visee, tournant, tracant, entourant, entiereProperty()));
    }

    private void preparerGestes() {
        var presser = getOnMousePressed();
        var deplacer = getOnMouseDragged();
        var relacher = getOnMouseReleased();
        setOnMousePressed(e -> {
            presser.handle(e);
            saisi = tournant.get() && image.get() != null;
            departX = e.getX();
            departY = e.getY();
            geste = null;
            enTrace = tracant.get() && image.get() != null && e.getButton() == javafx.scene.input.MouseButton.PRIMARY;
            enTour = entourant.get() && image.get() != null && e.getButton() == javafx.scene.input.MouseButton.PRIMARY;
            if (enTour) tour.getPoints().setAll(e.getX(), e.getY());
            if (enTrace) {
                tracee.setStartX(e.getX());
                tracee.setStartY(e.getY());
            }
        });
        setOnMouseDragged(e -> {
            if (enTour) {
                tour.getPoints().addAll(e.getX(), e.getY());
                return;
            }
            if (enTrace) {
                tracee.setEndX(e.getX());
                tracee.setEndY(e.getY());
                tracee.setVisible(true);
                return;
            }
            if (!saisi) {
                deplacer.handle(e);
                return;
            }
            double dx = Math.abs(e.getX() - departX), dy = Math.abs(e.getY() - departY);
            if (geste == null && Math.max(dx, dy) < 6) return;
            if (geste == null) geste = e.isSecondaryButtonDown() || e.isShiftDown() ? Pivot.Geste.PENCHER
                    : dx >= dy ? Pivot.Geste.TOURNER : Pivot.Geste.BASCULER;
            glissement.glisser(position(departX, departY), position(e.getX(), e.getY()), geste, false);
        });
        setOnMouseReleased(e -> {
            relacher.handle(e);
            if (saisi && geste != null) glissement.glisser(position(departX, departY), position(e.getX(), e.getY()), geste, true);
            saisi = false;
            if (enTrace && tracee.isVisible()) ligne.accept(position(departX, departY), position(e.getX(), e.getY()));
            tracee.setVisible(false);
            enTrace = false;
            if (enTour) finirTour();
        });
    }

    private void finirTour() {
        enTour = false;
        List<double[]> points = new ArrayList<>();
        var b = tour.getBoundsInLocal();
        for (int i = 0; i + 1 < tour.getPoints().size(); i += 2) {
            double[] p = position(tour.getPoints().get(i), tour.getPoints().get(i + 1));
            points.add(new double[]{Math.clamp(p[0], 0, 1), Math.clamp(p[1], 0, 1)});
        }
        tour.getPoints().clear();
        if (points.size() >= 4 && Math.max(b.getWidth(), b.getHeight()) > 8) boucle.accept(points);
    }

    /** Montre le dernier défaut entouré et l'endroit copié ; points de l'image, de 0 à 1, null hors de l'image. */
    void montrerZones(List<double[]> defaut, List<double[]> copie) {
        tourZone = defaut;
        tourOrigine = copie;
        requestLayout();
    }

    private void tracer(Path chemin, List<double[]> points) {
        chemin.getElements().clear();
        double[] avant = null;
        for (int i = 0; i <= points.size() && !points.isEmpty(); i++) {
            double[] p = points.get(i % points.size());
            if (p != null) {
                double px = x + p[0] * image.get().getWidth() * echelle, py = y + p[1] * image.get().getHeight() * echelle;
                // D'un bord à l'autre d'une photo 360°, le tour continue de l'autre côté.
                boolean suite = avant != null && Math.abs(avant[0] - p[0]) < 0.5;
                chemin.getElements().add(suite ? new LineTo(px, py) : new MoveTo(px, py));
            }
            avant = p;
        }
    }

    private double[] position(double sx, double sy) {
        return new double[]{(sx - x) / (image.get().getWidth() * echelle), (sy - y) / (image.get().getHeight() * echelle)};
    }

    /** Vrai tant que l'image est tenue à la souris. */
    boolean enMouvement() {
        return saisi;
    }

    /** Recouvre l'aperçu d'une image provisoire, jusqu'au prochain aperçu. */
    void simuler(int[] pixels, int l, int h) {
        WritableImage image = simulation.getImage() instanceof WritableImage w && w.getWidth() == l && w.getHeight() == h
                ? w : new WritableImage(l, h);
        image.getPixelWriter().setPixels(0, 0, l, h, PixelFormat.getIntArgbInstance(), pixels, 0, l);
        simulation.setImage(image);
        requestLayout();
    }

    /** Remplace l'aperçu ; {@code detaillee}, facultative, sert au zoom. */
    void montrer(Image nouvelle, Image detaillee) {
        finesse = nouvelle == null || detaillee == null ? 1 : detaillee.getWidth() / nouvelle.getWidth();
        simulation.setImage(null);
        remplacer(nouvelle, detaillee);
        image.set(nouvelle);
    }

    /** Aperçu affiché, null s'il n'y en a pas. */
    Image getImage() {
        return image.get();
    }

    /** Aperçu affiché, à suivre. */
    ReadOnlyObjectProperty<Image> imageProperty() {
        return image.getReadOnlyProperty();
    }

    /** Au-delà, on ne verrait plus que les pixels de l'aperçu, moins fins que ceux de l'image enregistrée. */
    @Override
    double echelleMax() {
        return Math.max(3 * finesse, 2 * echelleAjustee());
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (image.get() == null) return;
        double l = image.get().getWidth() * echelle, h = image.get().getHeight() * echelle;
        simulation.setFitWidth(l);
        simulation.setFitHeight(h);
        simulation.relocate(x, y);
        tracer(zone, tourZone);
        tracer(origine, tourOrigine);
        vertical.setStartX(x + l / 2);
        vertical.setEndX(x + l / 2);
        vertical.setStartY(y);
        vertical.setEndY(y + h);
        horizontal.setStartX(x);
        horizontal.setEndX(x + l);
        horizontal.setStartY(y + h / 2);
        horizontal.setEndY(y + h / 2);
    }
}
