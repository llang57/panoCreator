package pano;

import javafx.animation.PauseTransition;
import javafx.scene.Cursor;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.Region;
import javafx.util.Duration;

import java.nio.IntBuffer;

/** Montre un panorama de l'intérieur : glisser pour regarder autour de soi, molette pour zoomer. */
class VuePanorama extends Region {

    private static final double CHAMP_MIN = Math.toRadians(8), CHAMP_MAX = Math.toRadians(100);
    /** Au-delà, une image de moindre définition est dessinée pendant les mouvements. */
    private static final long LENT = 30_000_000;

    private final ImageView ecran = new ImageView();
    private final PauseTransition repos = new PauseTransition(Duration.millis(150));
    private Panorama panorama;
    private PixelBuffer<IntBuffer> tampon;
    private int[] pixels = {};
    private int largeurTampon;
    private double lacet, elevation, champ = Math.toRadians(65);     // champ vertical
    private double sourisX, sourisY;
    private boolean lent;

    VuePanorama() {
        getChildren().add(ecran);
        setStyle("-fx-background-color: black;");
        setFocusTraversable(true);
        setCursor(Cursor.OPEN_HAND);
        repos.setOnFinished(e -> dessiner(1));
        setOnMousePressed(e -> {
            requestFocus();
            sourisX = e.getX();
            sourisY = e.getY();
            setCursor(Cursor.CLOSED_HAND);
        });
        setOnMouseReleased(e -> setCursor(Cursor.OPEN_HAND));
        setOnMouseDragged(e -> {
            if (e.getButton() != MouseButton.PRIMARY) return;
            double f = focale(getHeight());
            tourner((sourisX - e.getX()) / f, (e.getY() - sourisY) / f);
            sourisX = e.getX();
            sourisY = e.getY();
        });
        setOnScroll(e -> {
            if (e.getDeltaY() != 0) zoomer(Math.pow(0.9975, e.getDeltaY()));
        });
        setOnZoom(e -> zoomer(1 / e.getZoomFactor()));
        setOnKeyPressed(this::clavier);
    }

    /** Montre un panorama, regardé en son milieu. */
    void montrer(Panorama nouveau) {
        panorama = nouveau;
        Champ c = nouveau.champ();
        double pas = 2 * Math.PI / c.total();
        lacet = c.largeur() >= c.total() ? 0 : (c.gauche() + c.largeur() / 2.0) * pas - Math.PI;
        elevation = c.hauteur() * 2 >= c.total() ? 0 : Math.PI / 2 - (c.haut() + c.hauteur() / 2.0) * pas;
        champ = Math.toRadians(65);
        bouger();
    }

    private void clavier(KeyEvent e) {
        double pas = champ / 12;
        switch (e.getCode()) {
            case LEFT -> tourner(-pas, 0);
            case RIGHT -> tourner(pas, 0);
            case UP -> tourner(0, pas);
            case DOWN -> tourner(0, -pas);
            case ADD, PLUS, EQUALS, PAGE_UP -> zoomer(0.9);
            case SUBTRACT, MINUS, PAGE_DOWN -> zoomer(1 / 0.9);
            default -> {
                return;
            }
        }
        e.consume();
    }

    /** Tourne le regard, en radians. */
    void tourner(double droite, double haut) {
        lacet += droite;
        elevation += haut;
        bouger();
    }

    /** Resserre la vue si le facteur est inférieur à 1, l'élargit sinon. */
    void zoomer(double facteur) {
        champ *= facteur;
        bouger();
    }

    private double focale(double hauteur) {
        return hauteur / 2 / Math.tan(champ / 2);
    }

    private void bouger() {
        if (panorama == null || getWidth() < 1 || getHeight() < 1) return;
        borner();
        dessiner(lent ? 2 : 1);
        if (lent) repos.playFromStart();
    }

    /** Garde la vue dans l'image : un panorama partiel n'a rien à montrer autour. */
    private void borner() {
        Champ c = panorama.champ();
        double pas = 2 * Math.PI / c.total(), rapport = getWidth() / getHeight();
        double largeur = c.largeur() * pas, hauteur = c.hauteur() * pas;
        boolean tour = c.largeur() >= c.total(), entier = c.hauteur() * 2 >= c.total();
        double max = CHAMP_MAX;
        if (!entier) max = Math.min(max, hauteur);
        if (!tour) max = Math.min(max, 2 * Math.atan(Math.tan(Math.min(largeur, Math.PI * 0.8) / 2) / rapport));
        champ = Math.clamp(champ, Math.min(CHAMP_MIN, max), max);

        double dessus = Math.PI / 2 - c.haut() * pas, dessous = dessus - hauteur;
        double min = entier ? -Math.PI / 2 : dessous + champ / 2;
        elevation = Math.clamp(elevation, min, Math.max(min, entier ? Math.PI / 2 : dessus - champ / 2));
        if (tour) return;
        // En regardant vers le haut ou le bas, les coins de la vue s'écartent davantage que son milieu.
        double profondeur = Math.cos(elevation) - Math.tan(champ / 2) * Math.abs(Math.sin(elevation));
        double demi = Math.atan2(Math.tan(champ / 2) * rapport, profondeur), gauche = c.gauche() * pas - Math.PI;
        demi = Math.min(demi, largeur / 2);
        lacet = Math.clamp(lacet, gauche + demi, Math.max(gauche + demi, gauche + largeur - demi));
    }

    private void dessiner(int reduction) {
        if (panorama == null || getScene() == null) return;
        double echelle = (getScene().getWindow() == null ? 1 : getScene().getWindow().getRenderScaleX()) / reduction;
        int l = Math.max(1, (int) Math.round(getWidth() * echelle)), h = Math.max(1, (int) Math.round(getHeight() * echelle));
        if (pixels.length != l * h || largeurTampon != l) {
            pixels = new int[l * h];
            largeurTampon = l;
            tampon = new PixelBuffer<>(l, h, IntBuffer.wrap(pixels), PixelFormat.getIntArgbPreInstance());
            ecran.setImage(new WritableImage(tampon));
        }
        long debut = System.nanoTime();
        panorama.dessiner(lacet, elevation, focale(h), l, h, pixels);
        if (reduction == 1) lent = System.nanoTime() - debut > LENT;
        tampon.updateBuffer(b -> null);
        ecran.setFitWidth(getWidth());
        ecran.setFitHeight(getHeight());
    }

    @Override
    protected void layoutChildren() {
        ecran.relocate(0, 0);
        bouger();
    }
}
