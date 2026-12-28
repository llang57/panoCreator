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

import java.util.function.BiConsumer;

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
        visibleProperty().bind(image.isNotNull());      // laisse passer les clics vers l'invite
        cursorProperty().bind(javafx.beans.binding.Bindings.createObjectBinding(
                () -> tournant.get() ? Cursor.MOVE : visee.get() || tracant.get() ? Cursor.CROSSHAIR : entiereProperty().get() ? Cursor.DEFAULT : Cursor.OPEN_HAND, visee, tournant, tracant, entiereProperty()));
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
            if (enTrace) {
                tracee.setStartX(e.getX());
                tracee.setStartY(e.getY());
            }
        });
        setOnMouseDragged(e -> {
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
        });
    }

    private double[] position(double sx, double sy) {
        return new double[]{(sx - x) / (image.get().getWidth() * echelle), (sy - y) / (image.get().getHeight() * echelle)};
    }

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

    void montrer(Image nouvelle, Image detaillee) {
        finesse = nouvelle == null || detaillee == null ? 1 : detaillee.getWidth() / nouvelle.getWidth();
        simulation.setImage(null);
        remplacer(nouvelle, detaillee);
        image.set(nouvelle);
    }

    Image getImage() {
        return image.get();
    }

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
