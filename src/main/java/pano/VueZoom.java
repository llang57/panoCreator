package pano;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;

/** Photo zoomable (molette), déplaçable (glisser) et cliquable, avec des repères numérotés et une loupe sous la souris. */
class VueZoom extends Pane {

    private record Repere(double u, double v, Circle cercle, Label numero) {
    }

    private record Pastille(double u, double v, Circle cercle) {
    }

    private static final double RAYON = 4, RAYON_LOUPE = 75, GROSSISSEMENT = 3.5;

    /** Reçoit le rang de la pastille survolée, -1 s'il n'y en a pas. */
    IntConsumer survol = rang -> { };
    private final List<Pastille> pastilles = new ArrayList<>();
    private int soulignee = -1;
    private final ImageView vue = new ImageView();
    private final List<Repere> reperes = new ArrayList<>();
    private Image image, fine;                  // la seconde, plus détaillée, sert dès qu'on agrandit
    /** Place laissée autour de l'image entière. */
    double marge;
    double x, y, echelle = 1;                   // position de l'image dans la vue
    private final ReadOnlyBooleanWrapper ajustee = new ReadOnlyBooleanWrapper(true);
    private double sourisX = -1, sourisY = -1;
    private boolean dedans, glisse;

    private boolean loupeActive;
    private double[] epingle;
    private final ImageView agrandie = new ImageView();
    private final Pane verre = new Pane(agrandie);
    private final Circle cerclage = new Circle(RAYON_LOUPE);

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
        preparerLoupe();

        setOnScroll(e -> {
            if (image != null && e.getDeltaY() != 0) zoomer(e.getDeltaY() > 0 ? 1.25 : 0.8, e.getX(), e.getY());
            e.consume();
        });
        setOnMousePressed(e -> {
            sourisX = e.getX();
            sourisY = e.getY();
        });
        setOnMouseDragged(e -> {
            if (e.isStillSincePress()) return;
            x += e.getX() - sourisX;                   // sans effet si l'image entière est affichée
            y += e.getY() - sourisY;
            sourisX = e.getX();
            sourisY = e.getY();
            glisse = true;
            requestLayout();
        });
        setOnMouseReleased(e -> {
            glisse = false;
            requestLayout();
        });
        setOnMouseMoved(e -> {
            sourisX = e.getX();
            sourisY = e.getY();
            dedans = true;
            survol.accept(pastilleSous(sourisX, sourisY));
            if (loupeActive) requestLayout();
        });
        setOnMouseExited(e -> {
            dedans = false;
            survol.accept(-1);
            requestLayout();
        });
        setOnMouseClicked(e -> {
            if (image == null || e.getButton() != MouseButton.PRIMARY || !e.isStillSincePress()) return;
            double px = (e.getX() - x) / echelle, py = (e.getY() - y) / echelle;
            if (px < 0 || py < 0 || px >= image.getWidth() || py >= image.getHeight()) return;
            pointer.accept((px - image.getWidth() / 2) / cote(), (py - image.getHeight() / 2) / cote());
        });
    }

    private void preparerLoupe() {
        verre.getStyleClass().add("verre");
        verre.setClip(new Circle(RAYON_LOUPE, RAYON_LOUPE, RAYON_LOUPE));
        Line horizontal = new Line(0, RAYON_LOUPE, 2 * RAYON_LOUPE, RAYON_LOUPE), vertical = new Line(RAYON_LOUPE, 0, RAYON_LOUPE, 2 * RAYON_LOUPE);
        for (Line trait : new Line[]{horizontal, vertical}) trait.getStyleClass().add("mire");
        verre.getChildren().addAll(horizontal, vertical);
        cerclage.getStyleClass().add("cerclage");
        for (var n : new javafx.scene.Node[]{verre, cerclage}) {
            n.setManaged(false);
            n.setMouseTransparent(true);
            n.setVisible(false);
            n.setViewOrder(-1);                        // au-dessus des repères ajoutés ensuite
            getChildren().add(n);
        }
    }

    /** Montre ou cache la loupe. */
    void activerLoupe(boolean active) {
        loupeActive = active;
        requestLayout();
    }

    /** Quand la souris est ailleurs, garde la loupe sur ce point ; null pour la retirer. */
    void epingler(double[] point) {
        epingle = point;
        requestLayout();
    }

    /** Montre une image, sans version plus détaillée. */
    void afficher(Image nouvelle) {
        afficher(nouvelle, null);
    }

    /** @param detaillee même image en plus grand, ou null */
    void afficher(Image nouvelle, Image detaillee) {
        image = nouvelle;
        fine = detaillee;
        agrandie.setImage(nouvelle);
        if (nouvelle == null) vue.setImage(null);
        ajustee.set(true);
        requestLayout();
    }

    /** Remplace l'image par une nouvelle version sans perdre le zoom, si elle a gardé ses proportions. */
    void remplacer(Image nouvelle, Image detaillee) {
        boolean garder = image != null && nouvelle != null && !ajustee.get()
                && Math.abs(image.getWidth() * nouvelle.getHeight() / (image.getHeight() * nouvelle.getWidth()) - 1) < 0.01;
        double rapport = garder ? image.getWidth() / nouvelle.getWidth() : 1;
        afficher(nouvelle, detaillee);
        if (!garder) return;
        echelle *= rapport;
        ajustee.set(false);
    }

    /** Vrai quand l'image est montrée en entier. */
    ReadOnlyBooleanProperty entiereProperty() {
        return ajustee.getReadOnlyProperty();
    }

    /** Revient à l'image entière. */
    void montrerEntiere() {
        ajustee.set(true);
        requestLayout();
    }

    /** Retire tous les repères et toutes les pastilles. */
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

    /** Ajoute un repère numéroté, à une position donnée en fractions de l'image. */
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
        return Math.max(image.getWidth(), image.getHeight());
    }

    /** Zoome autour du milieu de la vue. */
    void zoomer(double facteur) {
        if (image != null) zoomer(facteur, getWidth() / 2, getHeight() / 2);
    }

    /** Agrandit ou réduit autour du point (cx, cy) de la vue. */
    void zoomer(double facteur, double cx, double cy) {
        double nouvelle = Math.min(echelleMax(), echelle * facteur);
        if (nouvelle <= echelleAjustee()) {
            ajustee.set(true);
        } else {
            x = cx - (cx - x) * nouvelle / echelle;
            y = cy - (cy - y) * nouvelle / echelle;
            echelle = nouvelle;
            ajustee.set(false);
        }
        requestLayout();
    }

    /** Fait glisser l'image si ce point est hors de vue. */
    void rendreVisible(double u, double v) {
        double px = versX(u), py = versY(v);
        if (ajustee.get() || px > 30 && py > 30 && px < getWidth() - 30 && py < getHeight() - 30) return;
        x += getWidth() / 2 - px;
        y += getHeight() / 2 - py;
        requestLayout();
    }

    /** Plus fort agrandissement permis. */
    double echelleMax() {
        return Math.max(16, 2 * echelleAjustee());
    }

    /** Échelle qui montre l'image entière. */
    double echelleAjustee() {
        return Math.max(1e-6, Math.min((getWidth() - 2 * marge) / image.getWidth(), (getHeight() - 2 * marge) / image.getHeight()));
    }

    private double versX(double u) {
        return x + (u * cote() + image.getWidth() / 2) * echelle;
    }

    private double versY(double v) {
        return y + (v * cote() + image.getHeight() / 2) * echelle;
    }

    /** Une image plus petite que la vue est centrée ; une plus grande ne laisse pas de vide sur les bords. */
    private static double borner(double position, double taille, double vue) {
        return taille <= vue ? (vue - taille) / 2 : Math.clamp(position, vue - taille, 0);
    }

    @Override
    protected void layoutChildren() {
        if (image != null) {
            if (ajustee.get()) echelle = echelleAjustee();
            double l = image.getWidth() * echelle, h = image.getHeight() * echelle;
            x = borner(x, l, getWidth());
            y = borner(y, h, getHeight());
            Image montree = fine != null && echelle > 0.9 ? fine : image;
            if (vue.getImage() != montree) vue.setImage(montree);
            vue.setFitWidth(l);
            vue.setFitHeight(h);
            vue.relocate(x, y);
            vue.setSmooth(l < 2 * montree.getWidth());              // pixels visibles à fort grossissement
            for (Pastille p : pastilles) {
                p.cercle.setCenterX(versX(p.u));
                p.cercle.setCenterY(versY(p.v));
            }
            for (Repere r : reperes) {
                double px = versX(r.u), py = versY(r.v);
                r.cercle.setCenterX(px);
                r.cercle.setCenterY(py);
                r.numero.relocate(px + 9, py - 22);
            }
        }
        placerLoupe();
        super.layoutChildren();
    }

    private void placerLoupe() {
        double cx = sourisX, cy = sourisY;
        if (!dedans && epingle != null && image != null) {
            cx = versX(epingle[0]);
            cy = versY(epingle[1]);
        }
        boolean visible = loupeActive && image != null && !glisse && (dedans || epingle != null)
                && cx >= x && cy >= y && cx <= x + image.getWidth() * echelle && cy <= y + image.getHeight() * echelle;
        verre.setVisible(visible);
        cerclage.setVisible(visible);
        if (!visible) return;
        double grande = Math.min(24, Math.max(GROSSISSEMENT * echelle, 2));
        agrandie.setFitWidth(image.getWidth() * grande);
        agrandie.setFitHeight(image.getHeight() * grande);
        agrandie.setSmooth(grande < 6);
        agrandie.relocate(RAYON_LOUPE - (cx - x) / echelle * grande, RAYON_LOUPE - (cy - y) / echelle * grande);
        verre.resizeRelocate(cx - RAYON_LOUPE, cy - RAYON_LOUPE, 2 * RAYON_LOUPE, 2 * RAYON_LOUPE);
        cerclage.setCenterX(cx);
        cerclage.setCenterY(cy);
    }
}
