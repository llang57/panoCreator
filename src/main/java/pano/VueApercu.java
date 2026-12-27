package pano;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Cursor;
import javafx.scene.image.Image;
import javafx.scene.shape.Line;

import java.util.function.BiConsumer;

/** Aperçu du panorama, zoomable, avec les traits du centre et de l'horizon pendant le choix du centre. */
class VueApercu extends VueZoom {

    /** Vrai pendant le choix du centre. */
    final BooleanProperty visee = new SimpleBooleanProperty();
    private final ReadOnlyObjectWrapper<Image> image = new ReadOnlyObjectWrapper<>();
    private final Line vertical = new Line(), horizontal = new Line();
    private double finesse = 1;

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
        for (Line trait : new Line[]{vertical, horizontal}) {
            trait.getStyleClass().add("axe");
            trait.setMouseTransparent(true);
            trait.visibleProperty().bind(visee);
            getChildren().add(trait);
        }
        visibleProperty().bind(image.isNotNull());      // laisse passer les clics vers l'invite
        cursorProperty().bind(javafx.beans.binding.Bindings.createObjectBinding(
                () -> visee.get() ? Cursor.CROSSHAIR : entiereProperty().get() ? Cursor.DEFAULT : Cursor.OPEN_HAND, visee, entiereProperty()));
    }

    void montrer(Image nouvelle, Image detaillee) {
        finesse = nouvelle == null || detaillee == null ? 1 : detaillee.getWidth() / nouvelle.getWidth();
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
