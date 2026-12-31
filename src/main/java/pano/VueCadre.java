package pano;

import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Pane;
import javafx.scene.shape.Rectangle;

/** Image avec un cadre dont on tire les bords et les coins ; ce qui est dehors est assombri. */
class VueCadre extends Pane {

    /** Plus petite part de l'image que l'on peut garder. */
    static final double MINIMUM = 0.02;
    private static final double PRISE = 12, MARGE = 8;

    /** Limites réglées par le cadre. */
    final ObjectProperty<Enregistrement.Limites> limites = new SimpleObjectProperty<>(Enregistrement.Limites.ENTIERES);
    private final ImageView image = new ImageView();
    private final Rectangle cadre = new Rectangle();
    private final Rectangle[] ombres = new Rectangle[4], poignees = new Rectangle[8];
    private Rectangle2D zone = Rectangle2D.EMPTY;
    private int bordX, bordY;                  // -1 : gauche ou haut, 1 : droite ou bas, 0 : aucun
    private boolean deplace;
    private double departX, departY;
    private Enregistrement.Limites depart;

    /** Montre l'aperçu, entier dans le cadre. */
    VueCadre(Image apercu) {
        image.setImage(apercu);
        image.setPreserveRatio(true);
        image.setSmooth(true);
        getChildren().add(image);
        for (int i = 0; i < 4; i++) getChildren().add(ombres[i] = rectangle("ombre"));
        cadre.getStyleClass().add("limites");
        getChildren().add(cadre);
        for (int i = 0; i < 8; i++) getChildren().add(poignees[i] = rectangle("poignee"));
        getChildren().forEach(n -> n.setMouseTransparent(true));
        setMinSize(200, 120);
        limites.addListener((o, avant, apres) -> requestLayout());
        setOnMouseMoved(e -> {
            viser(e);
            setCursor(bordX * bordY > 0 ? Cursor.NW_RESIZE : bordX * bordY < 0 ? Cursor.NE_RESIZE : bordX != 0 ? Cursor.H_RESIZE
                    : bordY != 0 ? Cursor.V_RESIZE : deplace ? Cursor.MOVE : Cursor.DEFAULT);
        });
        setOnMousePressed(e -> {
            viser(e);
            departX = e.getX();
            departY = e.getY();
            depart = limites.get();
        });
        setOnMouseDragged(this::tirer);
    }

    private static Rectangle rectangle(String style) {
        Rectangle r = new Rectangle(8, 8);
        r.getStyleClass().add(style);
        return r;
    }

    private void viser(MouseEvent e) {
        double x = e.getX(), y = e.getY(), x1 = cadre.getX(), y1 = cadre.getY(), x2 = x1 + cadre.getWidth(), y2 = y1 + cadre.getHeight();
        boolean pres = x > x1 - PRISE && x < x2 + PRISE && y > y1 - PRISE && y < y2 + PRISE;
        bordX = pres ? bord(x, x1, x2) : 0;
        bordY = pres ? bord(y, y1, y2) : 0;
        deplace = pres && bordX == 0 && bordY == 0;
    }

    /** Le bord le plus proche, sans que la zone de prise ne couvre tout un cadre étroit. */
    private static int bord(double v, double debut, double fin) {
        double prise = Math.min(PRISE, (fin - debut) / 4);
        if (v < debut + prise) return -1;
        return v > fin - prise ? 1 : 0;
    }

    private void tirer(MouseEvent e) {
        if (depart == null || zone.getWidth() == 0) return;
        double dx = (e.getX() - departX) / zone.getWidth(), dy = (e.getY() - departY) / zone.getHeight();
        double g = depart.gauche(), h = depart.haut(), d = depart.droite(), b = depart.bas();
        if (deplace) {
            dx = Math.clamp(dx, -g, 1 - d);
            dy = Math.clamp(dy, -h, 1 - b);
            limites.set(new Enregistrement.Limites(g + dx, h + dy, d + dx, b + dy));
            return;
        }
        if (bordX < 0) g = Math.clamp(g + dx, 0, d - MINIMUM);
        if (bordX > 0) d = Math.clamp(d + dx, g + MINIMUM, 1);
        if (bordY < 0) h = Math.clamp(h + dy, 0, b - MINIMUM);
        if (bordY > 0) b = Math.clamp(b + dy, h + MINIMUM, 1);
        limites.set(new Enregistrement.Limites(g, h, d, b));
    }

    @Override
    protected void layoutChildren() {
        double libreL = Math.max(1, getWidth() - 2 * MARGE), libreH = Math.max(1, getHeight() - 2 * MARGE);
        double echelle = Math.min(libreL / image.getImage().getWidth(), libreH / image.getImage().getHeight());
        double l = image.getImage().getWidth() * echelle, h = image.getImage().getHeight() * echelle;
        double x0 = (getWidth() - l) / 2, y0 = (getHeight() - h) / 2;
        zone = new Rectangle2D(x0, y0, l, h);
        image.setFitWidth(l);
        image.setFitHeight(h);
        image.relocate(x0, y0);
        var c = limites.get();
        double x1 = x0 + c.gauche() * l, y1 = y0 + c.haut() * h, x2 = x0 + c.droite() * l, y2 = y0 + c.bas() * h;
        placer(cadre, x1, y1, x2, y2);
        placer(ombres[0], x0, y0, x0 + l, y1);
        placer(ombres[1], x0, y2, x0 + l, y0 + h);
        placer(ombres[2], x0, y1, x1, y2);
        placer(ombres[3], x2, y1, x0 + l, y2);
        for (int i = 0, k = 0; i < 9; i++) {
            if (i == 4) continue;
            double x = x1 + (x2 - x1) * (i % 3) / 2, y = y1 + (y2 - y1) * (i / 3) / 2;
            placer(poignees[k++], x - 4, y - 4, x + 4, y + 4);
        }
    }

    private static void placer(Rectangle r, double x1, double y1, double x2, double y2) {
        r.setX(x1);
        r.setY(y1);
        r.setWidth(Math.max(0, x2 - x1));
        r.setHeight(Math.max(0, y2 - y1));
    }
}
