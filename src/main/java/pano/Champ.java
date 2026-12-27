package pano;

import org.bytedeco.opencv.opencv_core.Rect;

import java.util.Locale;

/**
 * Place d'une image dans la sphère complète 360° × 180°, en projection équirectangulaire et en pixels.
 *
 * @param total  largeur qu'aurait la sphère complète ; sa hauteur en est la moitié
 * @param gauche position de l'image dans cette sphère, 0 étant à l'arrière
 * @param haut   idem, 0 étant le zénith
 */
record Champ(int total, int gauche, int haut, int largeur, int hauteur) {

    static Champ complet(int largeur, int hauteur) {
        return new Champ(largeur, 0, 0, largeur, hauteur);
    }

    /** Faute d'indication : 50° de haut, centré sur l'horizon, ou un tour entier si l'image est très allongée. */
    static Champ suppose(int largeur, int hauteur) {
        int total = Math.max(largeur, Math.max(2 * hauteur, hauteur * 360 / 50));
        return new Champ(total, (total - largeur) / 2, (total / 2 - hauteur) / 2, largeur, hauteur);
    }

    Champ decouper(Rect cadre) {
        return new Champ(total, gauche + cadre.x(), haut + cadre.y(), cadre.width(), cadre.height());
    }

    double horizontal() {
        return Math.min(360, 360.0 * largeur / total);
    }

    double vertical() {
        return Math.min(180, 360.0 * hauteur / total);
    }

    /** Pour l'utilisateur : « 156° × 38° ». */
    @Override
    public String toString() {
        return String.format(Locale.FRENCH, "%.0f° × %.0f°", horizontal(), vertical());
    }
}
