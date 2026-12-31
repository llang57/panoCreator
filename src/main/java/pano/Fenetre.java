package pano;

import org.bytedeco.opencv.opencv_core.Rect;

/**
 * Partie d'une image plus grande, en pixels : on ne calcule qu'elle, l'image entière n'existe pas forcément.
 *
 * @param largeur,hauteur de l'image entière
 * @param x,y             coin en haut à gauche ; dans une sphère, la partie peut passer d'un bord à l'autre
 */
record Fenetre(int largeur, int hauteur, int x, int y, int l, int h) {

    /** Partie d'une image quelle que soit sa taille : position des bords, de 0 à 1. */
    record Zone(double gauche, double haut, double droite, double bas) {
        static final Zone ENTIERE = new Zone(0, 0, 1, 1);

        /** Vrai si rien n'est laissé de côté. */
        boolean entiere() {
            return equals(ENTIERE);
        }

        /** La même, agrandie au besoin pour que son milieu soit celui de l'image. */
        Zone centrer(boolean enLargeur, boolean enHauteur) {
            double x = enLargeur ? Math.min(gauche, 1 - droite) : gauche, y = enHauteur ? Math.min(haut, 1 - bas) : haut;
            return new Zone(x, y, enLargeur ? 1 - x : droite, enHauteur ? 1 - y : bas);
        }

        /** Cette partie dans une image de cette taille, arrondie vers l'extérieur. */
        Fenetre dans(int largeur, int hauteur) {
            int x = (int) Math.floor(gauche * largeur + 1e-6), y = (int) Math.floor(haut * hauteur + 1e-6);
            return new Fenetre(largeur, hauteur, x, y, Math.max(1, (int) Math.ceil(droite * largeur - 1e-6) - x), Math.max(1, (int) Math.ceil(bas * hauteur - 1e-6) - y));
        }

        /**
         * Agrandissement permis à une image de {@code largeur} × {@code hauteur} pour que cette partie ne dépasse ni {@code pixels}
         * ni {@code cote} pixels de côté.
         */
        double echelle(double largeur, double hauteur, double pixels, double cote) {
            double l = (droite - gauche) * largeur, h = (bas - haut) * hauteur;
            return Math.min(Math.sqrt(pixels / (l * h)), cote / Math.max(l, h));
        }
    }

    /** L'image entière. */
    static Fenetre entiere(int largeur, int hauteur) {
        return new Fenetre(largeur, hauteur, 0, 0, largeur, hauteur);
    }

    /**
     * Partie d'une sphère équirectangulaire qui contient tout ce qui est à moins de {@code angle} radians d'une direction.
     *
     * @param largeur de la sphère entière
     */
    static Fenetre autour(double[] direction, double angle, int largeur) {
        int hauteur = largeur / 2;
        double lat = Math.asin(Math.clamp(direction[1], -1, 1)), lon = Math.atan2(direction[0], direction[2]);
        int haut = Math.max(0, (int) Math.floor((Math.max(-Math.PI / 2, lat - angle) / Math.PI + 0.5) * hauteur) - 1);
        int bas = Math.min(hauteur, (int) Math.ceil((Math.min(Math.PI / 2, lat + angle) / Math.PI + 0.5) * hauteur) + 1);
        double sinus = Math.sin(Math.min(angle, Math.PI / 2)) / Math.max(1e-9, Math.cos(lat));
        if (Math.abs(lat) + angle >= Math.PI / 2 || sinus >= 1) return new Fenetre(largeur, hauteur, 0, haut, largeur, bas - haut);      // un pôle est dedans
        double demi = Math.asin(sinus);
        int gauche = (int) Math.floor(((lon - demi) / (2 * Math.PI) + 0.5) * largeur) - 1, droite = (int) Math.ceil(((lon + demi) / (2 * Math.PI) + 0.5) * largeur) + 1;
        return droite - gauche >= largeur ? new Fenetre(largeur, hauteur, 0, haut, largeur, bas - haut)
                : new Fenetre(largeur, hauteur, gauche, haut, droite - gauche, bas - haut);
    }

    /** Largeur et hauteur de cette partie. */
    int[] taille() {
        return new int[]{l, h};
    }

    /** Vrai si le bord droit rejoint le gauche. */
    boolean tour() {
        return l == largeur;
    }

    /** Vrai si rien n'est laissé de côté. */
    boolean entiere() {
        return l == largeur && h == hauteur;
    }

    /** Vrai si les deux parties d'une même sphère ont des pixels en commun. */
    boolean touche(Fenetre autre) {
        return y < autre.y + autre.h && autre.y < y + h
                && (Math.floorMod(autre.x - x, largeur) < l || Math.floorMod(x - autre.x, largeur) < autre.l);
    }

    /** Colonne, dans cette partie, d'une position mesurée sur la sphère entière ; négative ou trop grande si elle est dehors. */
    double colonne(double position) {
        double c = position - x;
        if (tour()) return c;
        double milieu = c - l / 2.0;                              // au plus près : la partie peut chevaucher le raccord
        return c - largeur * Math.rint(milieu / largeur);
    }

    /** Place, dans l'image entière, d'un rectangle de cette partie. */
    Fenetre decouper(Rect r) {
        return new Fenetre(largeur, hauteur, x + r.x(), y + r.y(), r.width(), r.height());
    }

    /** La même, sans dépendre de la taille de l'image. */
    Zone zone() {
        return new Zone((double) x / largeur, (double) y / hauteur, (double) (x + l) / largeur, (double) (y + h) / hauteur);
    }
}
