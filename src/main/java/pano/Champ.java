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

    /** Champ d'une sphère complète. */
    static Champ complet(int largeur, int hauteur) {
        return new Champ(largeur, 0, 0, largeur, hauteur);
    }

    /** Champ d'une partie de sphère. */
    static Champ de(Fenetre f) {
        return new Champ(f.largeur(), f.x(), f.y(), f.l(), f.h());
    }

    /** Faute d'indication : 50° de haut, centré sur l'horizon, ou un tour entier si l'image est très allongée. */
    static Champ suppose(int largeur, int hauteur) {
        int total = Math.max(largeur, Math.max(2 * hauteur, hauteur * 360 / 50));
        return new Champ(total, (total - largeur) / 2, (total / 2 - hauteur) / 2, largeur, hauteur);
    }

    /** Champ de la partie {@code cadre} de l'image. */
    Champ decouper(Rect cadre) {
        return new Champ(total, gauche + cadre.x(), haut + cadre.y(), cadre.width(), cadre.height());
    }

    /** Place de la même image une fois mise à une autre taille. */
    Champ reduire(int l, int h) {
        if (l == largeur && h == hauteur) return this;
        if (largeur == total && hauteur == total / 2) return complet(l, h);
        double echelle = (double) l / largeur;
        int t = Math.max(l, 2 * Math.max(h, (int) Math.round(total * echelle / 2)));
        return new Champ(t, Math.clamp(Math.round(gauche * echelle), 0, t - l), Math.clamp(Math.round(haut * echelle), 0, t / 2 - h), l, h);
    }

    /** Largeur vue, en degrés. */
    double horizontal() {
        return Math.min(360, 360.0 * largeur / total);
    }

    /** Hauteur vue, en degrés. */
    double vertical() {
        return Math.min(180, 360.0 * hauteur / total);
    }

    /** Pour l'utilisateur : « 156° × 38° ». */
    @Override
    public String toString() {
        return String.format(Locale.FRENCH, "%.0f° × %.0f°", horizontal(), vertical());
    }
}
