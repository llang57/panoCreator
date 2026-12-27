package pano;

import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

/** Photo zoomable (molette), déplaçable (glisser) et cliquable, avec des repères numérotés. */
class VueZoom extends Pane {

    private record Repere(double u, double v, Circle cercle, Label numero) {
    }

    private record Pastille(double u, double v, Circle cercle) {
    }

    private static final double RAYON = 4;

    /** Reçoit le rang de la pastille survolée, -1 s'il n'y en a pas. */
    IntConsumer survol = rang -> { };
    private final List<Pastille> pastilles = new ArrayList<>();
    private int soulignee = -1;
    private final ImageView vue = new ImageView();
    private final List<Repere> reperes = new ArrayList<>();
    private double echelle = 1, x, y;           // position de l'image dans la vue
    private boolean ajustee = true;             // l'image entière est affichée
    private double sourisX, sourisY;

    /** @param pointer reçoit les coordonnées (u, v) du point cliqué */
    VueZoom(BiConsumer<Double, Double> pointer) {
        getStyleClass().add("vue-zoom");
        setMinSize(200, 200);
        setCursor(Cursor.CROSSHAIR);
        getChildren().add(vue);
        Rectangle decoupe = new Rectangle();
        decoupe.widthProperty().bind(widthProperty());
        decoupe.heightProperty().bind(heightProperty());
        setClip(decoupe);

        setOnScroll(e -> {
            if (vue.getImage() != null && e.getDeltaY() != 0) zoomer(e.getDeltaY() > 0 ? 1.25 : 0.8, e.getX(), e.getY());
            e.consume();
        });
        setOnMousePressed(e -> {
            sourisX = e.getX();
            sourisY = e.getY();
        });
        setOnMouseDragged(e -> {
            if (e.isStillSincePress()) return;
            x += e.getX() - sourisX;
            y += e.getY() - sourisY;
            sourisX = e.getX();
            sourisY = e.getY();
            ajustee = false;
            requestLayout();
        });
        setOnMouseMoved(e -> survol.accept(pastilleSous(e.getX(), e.getY())));
        setOnMouseExited(e -> survol.accept(-1));
        setOnMouseClicked(e -> {
            Image image = vue.getImage();
            if (image == null || e.getButton() != MouseButton.PRIMARY || !e.isStillSincePress()) return;
            double px = (e.getX() - x) / echelle, py = (e.getY() - y) / echelle;
            if (px < 0 || py < 0 || px >= image.getWidth() || py >= image.getHeight()) return;
            pointer.accept((px - image.getWidth() / 2) / cote(), (py - image.getHeight() / 2) / cote());
        });
    }

    void afficher(Image image) {
        vue.setImage(image);
        ajustee = true;
        requestLayout();
    }

    void effacerReperes() {
        for (Repere r : reperes) getChildren().removeAll(r.cercle, r.numero);
        reperes.clear();
        for (Pastille p : pastilles) getChildren().remove(p.cercle);
        pastilles.clear();
        soulignee = -1;
    }

    /** Point trouvé par le programme, plus discret qu'un repère. */
    void ajouterPastille(double u, double v, Color couleur) {
        Circle cercle = new Circle(RAYON, couleur);
        cercle.getStyleClass().add("pastille");
        cercle.setMouseTransparent(true);
        pastilles.add(new Pastille(u, v, cercle));
        getChildren().add(cercle);
    }

    /** Agrandit une pastille ; -1 pour aucune. */
    void souligner(int rang) {
        if (soulignee >= 0 && soulignee < pastilles.size()) pastilles.get(soulignee).cercle.setRadius(RAYON);
        soulignee = rang;
        if (rang < 0 || rang >= pastilles.size()) return;
        pastilles.get(rang).cercle.setRadius(2.5 * RAYON);
        pastilles.get(rang).cercle.toFront();
    }

    private int pastilleSous(double sx, double sy) {
        int proche = -1;
        double min = 12;
        for (int i = 0; i < pastilles.size(); i++) {
            Circle c = pastilles.get(i).cercle;
            double d = Math.hypot(c.getCenterX() - sx, c.getCenterY() - sy);
            if (d < min) {
                min = d;
                proche = i;
            }
        }
        return proche;
    }

    void ajouterRepere(double u, double v, String numero, boolean enAttente) {
        Circle cercle = new Circle(8);
        cercle.getStyleClass().add(enAttente ? "repere-attente" : "repere");
        Label texte = new Label(numero);
        texte.getStyleClass().add("repere-numero");
        cercle.setMouseTransparent(true);
        texte.setMouseTransparent(true);
        reperes.add(new Repere(u, v, cercle, texte));
        getChildren().addAll(cercle, texte);
    }

    private double cote() {
        return Math.max(vue.getImage().getWidth(), vue.getImage().getHeight());
    }

    private void zoomer(double facteur, double cx, double cy) {
        double nouvelle = Math.min(16, echelle * facteur);
        if (nouvelle <= echelleAjustee()) {
            ajustee = true;
        } else {
            x = cx - (cx - x) * nouvelle / echelle;
            y = cy - (cy - y) * nouvelle / echelle;
            echelle = nouvelle;
            ajustee = false;
        }
        requestLayout();
    }

    private double echelleAjustee() {
        return Math.min(getWidth() / vue.getImage().getWidth(), getHeight() / vue.getImage().getHeight());
    }

    @Override
    protected void layoutChildren() {
        Image image = vue.getImage();
        if (image != null) {
            if (ajustee) {
                echelle = echelleAjustee();
                x = (getWidth() - image.getWidth() * echelle) / 2;
                y = (getHeight() - image.getHeight() * echelle) / 2;
            }
            vue.setFitWidth(image.getWidth() * echelle);
            vue.setFitHeight(image.getHeight() * echelle);
            vue.relocate(x, y);
            vue.setSmooth(echelle < 2);              // pixels visibles à fort grossissement
            for (Pastille p : pastilles) {
                p.cercle.setCenterX(x + (p.u * cote() + image.getWidth() / 2) * echelle);
                p.cercle.setCenterY(y + (p.v * cote() + image.getHeight() / 2) * echelle);
            }
            for (Repere r : reperes) {
                double px = x + (r.u * cote() + image.getWidth() / 2) * echelle;
                double py = y + (r.v * cote() + image.getHeight() / 2) * echelle;
                r.cercle.setCenterX(px);
                r.cercle.setCenterY(py);
                r.numero.relocate(px + 9, py - 22);
            }
        }
        super.layoutChildren();
    }
}
