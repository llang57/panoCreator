package pano;

import java.util.Collection;

/**
 * Zones peintes sur une photo : à effacer du panorama, ou à y montrer de préférence. Ne change jamais une fois créé.
 *
 * @param teintes {@link #RIEN}, {@link #EFFACER} ou {@link #GARDER}, ligne par ligne
 */
record Masque(int largeur, int hauteur, byte[] teintes) {

    static final byte RIEN = 0, EFFACER = 1, GARDER = 2;
    private static final int COTE = 800;            // bien plus fin que la carte des raccords

    /** Masque vierge aux proportions d'une photo. */
    static Masque vierge(int largeur, int hauteur) {
        double e = (double) COTE / Math.max(largeur, hauteur);
        int l = Math.max(1, (int) Math.round(largeur * e)), h = Math.max(1, (int) Math.round(hauteur * e));
        return new Masque(l, h, new byte[l * h]);
    }

    /** Teinte au point (x, y) de la photo, de 0 à 1. */
    byte teinte(double x, double y) {
        return teintes[Math.clamp((int) (y * hauteur), 0, hauteur - 1) * largeur + Math.clamp((int) (x * largeur), 0, largeur - 1)];
    }

    /** Vrai si rien n'est peint. */
    boolean vide() {
        for (byte t : teintes) if (t != RIEN) return false;
        return true;
    }

    /** Trait de pinceau rond entre deux points, en pixels du masque. */
    Masque peindre(double x1, double y1, double x2, double y2, double rayon, byte teinte) {
        byte[] t = teintes.clone();
        double dx = x2 - x1, dy = y2 - y1, longueur2 = dx * dx + dy * dy;
        int haut = Math.max(0, (int) (Math.min(y1, y2) - rayon)), bas = Math.min(hauteur - 1, (int) (Math.max(y1, y2) + rayon));
        int gauche = Math.max(0, (int) (Math.min(x1, x2) - rayon)), droite = Math.min(largeur - 1, (int) (Math.max(x1, x2) + rayon));
        for (int y = haut; y <= bas; y++)
            for (int x = gauche; x <= droite; x++) {
                double px = x + 0.5 - x1, py = y + 0.5 - y1;
                double k = longueur2 == 0 ? 0 : Math.clamp((px * dx + py * dy) / longueur2, 0, 1);
                if (Math.hypot(px - k * dx, py - k * dy) <= rayon) t[y * largeur + x] = teinte;
            }
        return new Masque(largeur, hauteur, t);
    }

    /** Réunit les masques des expositions d'une même vue, qui n'en font plus qu'une ; effacer l'emporte. */
    static Masque reunir(Collection<Masque> masques) {
        Masque premier = masques.iterator().next();
        if (masques.size() == 1) return premier;
        byte[] t = new byte[premier.teintes.length];
        for (Masque m : masques)
            for (int y = 0; y < premier.hauteur; y++)
                for (int x = 0; x < premier.largeur; x++) {
                    byte v = m.teinte((x + 0.5) / premier.largeur, (y + 0.5) / premier.hauteur);
                    int p = y * premier.largeur + x;
                    if (v == EFFACER || t[p] == RIEN) t[p] = v;
                }
        return new Masque(premier.largeur, premier.hauteur, t);
    }
}
