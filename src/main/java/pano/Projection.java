package pano;

/** Projette une direction de l'espace sur une photo de dimensions données. */
final class Projection {

    private final double[] r;
    private final Objectif.Type type;
    private final double focale, cercle;
    private final Objectif.Inverse inverse;
    private final double cote, cx, cy;
    private final int largeur, hauteur;

    /** Prépare la projection d'une photo de cette taille. */
    Projection(Objectif objectif, double[] rotation, int largeur, int hauteur) {
        this.r = rotation;
        this.type = objectif.type();
        this.focale = objectif.focale();
        this.cercle = objectif.cercle();
        this.inverse = objectif.inverse();
        this.largeur = largeur;
        this.hauteur = hauteur;
        this.cote = Math.max(largeur, hauteur);
        this.cx = largeur / 2.0 + objectif.dx() * cote;
        this.cy = hauteur / 2.0 + objectif.dy() * cote;
    }

    /**
     * @param sortie reçoit x, y (en pixels) et le carré de la distance au centre optique (grand côté = 1)
     * @return faux si la direction n'est pas visible sur la photo
     */
    boolean projeter(double x, double y, double z, double[] sortie) {
        double c = r[2] * x + r[5] * y + r[8] * z;
        double a = r[0] * x + r[3] * y + r[6] * z;
        double b = r[1] * x + r[4] * y + r[7] * z;
        double echelle;
        if (type == Objectif.Type.RECTILIGNE) {
            if (c <= 1e-3) return false;
            echelle = focale / c;
        } else {                                  // un fisheye peut voir au-delà de 90° de son axe
            double h = Math.sqrt(a * a + b * b);
            echelle = h < 1e-9 ? focale : focale * type.rayon(Math.atan2(h, c)) / h;
        }
        a *= echelle;
        b *= echelle;
        double k = inverse.rapport(a * a + b * b);
        if (k < 0) return false;
        a *= k;
        b *= k;
        sortie[0] = a * cote + cx;
        sortie[1] = b * cote + cy;
        sortie[2] = a * a + b * b;
        return sortie[0] >= 0 && sortie[1] >= 0 && sortie[0] < largeur && sortie[1] < hauteur;
    }

    /** Distance au bord le plus proche, en fraction du grand côté. */
    double marge(double px, double py) {
        double bord = Math.min(Math.min(px, largeur - px), Math.min(py, hauteur - py)) / cote;
        return cercle >= Objectif.SANS_CERCLE ? bord
                : Math.min(bord, cercle - Math.hypot(px - cx, py - cy) / cote);
    }
}
