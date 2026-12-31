package pano;

import javafx.scene.Cursor;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.shape.Circle;

import java.util.function.Consumer;

/** Photo sur laquelle on peint un masque. Le bouton gauche peint, le droit déplace, la molette zoome. */
class VueMasque extends VueZoom {

    private static final int ROUGE = 0x99DC2626, VERT = 0x8016A34A;

    /** Teinte du pinceau et rayon en pixels d'écran : zoomer affine donc le trait. */
    byte teinte = Masque.EFFACER;
    double rayon = 25;
    private final Consumer<Masque> trace;
    private final ImageView calque = new ImageView();
    private final Circle pinceau = new Circle();
    private Image photo;
    private Masque masque;
    private double dernierX, dernierY;
    private boolean peint;

    /** @param trace reçoit le masque à la fin de chaque trait */
    VueMasque(Consumer<Masque> trace) {
        super((u, v) -> { });
        this.trace = trace;
        calque.setMouseTransparent(true);
        calque.setSmooth(false);
        pinceau.getStyleClass().add("pinceau");
        pinceau.setMouseTransparent(true);
        pinceau.setVisible(false);
        getChildren().addAll(calque, pinceau);
        setCursor(Cursor.CROSSHAIR);

        var presser = getOnMousePressed();
        var glisser = getOnMouseDragged();
        var relacher = getOnMouseReleased();
        var bouger = getOnMouseMoved();
        var sortir = getOnMouseExited();
        setOnMousePressed(e -> {
            presser.handle(e);
            if (e.getButton() != MouseButton.PRIMARY || masque == null) return;
            peint = true;
            dernierX = e.getX();
            dernierY = e.getY();
            peindre(e);
        });
        setOnMouseDragged(e -> {
            suivre(e);
            if (peint) peindre(e);
            else glisser.handle(e);
        });
        setOnMouseReleased(e -> {
            relacher.handle(e);
            if (!peint) return;
            peint = false;
            trace.accept(masque);
        });
        setOnMouseMoved(e -> {
            bouger.handle(e);
            suivre(e);
        });
        setOnMouseExited(e -> {
            sortir.handle(e);
            pinceau.setVisible(false);
        });
    }

    /** Montre une photo et ce qui y est peint. */
    void afficher(Image nouvelle, Masque peint) {
        photo = nouvelle;
        afficher(nouvelle);
        changer(peint);
    }

    /** Remplace le masque sans toucher au zoom. */
    void changer(Masque nouveau) {
        masque = nouveau;
        dessiner();
        requestLayout();
    }

    private void suivre(MouseEvent e) {
        pinceau.setVisible(masque != null);
        pinceau.setCenterX(e.getX());
        pinceau.setCenterY(e.getY());
        pinceau.setRadius(rayon);
    }

    private void peindre(MouseEvent e) {
        double k = masque.largeur() / (photo.getWidth() * echelle);
        masque = masque.peindre((dernierX - x) * k, (dernierY - y) * k, (e.getX() - x) * k, (e.getY() - y) * k,
                Math.max(0.8, rayon * k), teinte);
        dernierX = e.getX();
        dernierY = e.getY();
        dessiner();
    }

    private void dessiner() {
        if (masque == null) {
            calque.setImage(null);
            return;
        }
        int[] pixels = new int[masque.teintes().length];
        for (int i = 0; i < pixels.length; i++)
            pixels[i] = switch (masque.teintes()[i]) {
                case Masque.EFFACER -> ROUGE;
                case Masque.GARDER -> VERT;
                default -> 0;
            };
        WritableImage image = calque.getImage() instanceof WritableImage w && w.getWidth() == masque.largeur()
                && w.getHeight() == masque.hauteur() ? w : new WritableImage(masque.largeur(), masque.hauteur());
        image.getPixelWriter().setPixels(0, 0, masque.largeur(), masque.hauteur(), PixelFormat.getIntArgbInstance(), pixels, 0, masque.largeur());
        calque.setImage(image);
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (photo == null) return;
        calque.setFitWidth(photo.getWidth() * echelle);
        calque.setFitHeight(photo.getHeight() * echelle);
        calque.relocate(x, y);
    }
}
