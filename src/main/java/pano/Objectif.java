package pano;

/**
 * Objectif commun à toutes les photos : type de projection, focale et distorsion radiale.
 * Les longueurs sont rapportées au plus grand côté de la photo : le modèle vaut à toute résolution.
 * Repère de l'appareil : x à droite, y en bas, z devant.
 *
 * @param cercle rayon du disque image ; au-delà, un fisheye circulaire ne donne que du noir
 * @param dx     décalage du centre optique par rapport au centre de la photo
 */
record Objectif(Type type, double focale, double k1, double k2, double cercle, double dx, double dy) {

    static final double SANS_CERCLE = 1;

    /** Lien entre l'angle à l'axe optique et la distance au centre de la photo, pour une focale de 1. */
    enum Type {
        RECTILIGNE("objectif classique") {
            @Override
            double angle(double rayon) {
                return Math.atan(rayon);
            }

            @Override
            double rayon(double angle) {
                return angle < 1.55 ? Math.tan(angle) : Double.POSITIVE_INFINITY;
            }
        },
        /** La plupart des fisheyes photographiques. */
        EQUISOLIDE("fisheye") {
            @Override
            double angle(double rayon) {
                return 2 * Math.asin(Math.min(1, rayon / 2));
            }

            @Override
            double rayon(double angle) {
                return 2 * Math.sin(angle / 2);
            }
        },
        EQUIDISTANT("fisheye") {
            @Override
            double angle(double rayon) {
                return Math.min(Math.PI, rayon);
            }

            @Override
            double rayon(double angle) {
                return angle;
            }
        };

        /** Nom courant, traduit seulement à l'affichage. */
        final String libelle;

        Type(String libelle) {
            this.libelle = libelle;
        }

        /** Angle avec l'axe de visée, en radians, d'un rayon exprimé en focales. */
        abstract double angle(double rayon);

        /** Rayon, exprimé en focales, d'un angle avec l'axe de visée. */
        abstract double rayon(double angle);
    }

    /** Objectif classique, sans cercle d'image. */
    Objectif(double focale, double k1, double k2) {
        this(Type.RECTILIGNE, focale, k1, k2, SANS_CERCLE);
    }

    /** Objectif dont l'axe passe par le centre de la photo. */
    Objectif(Type type, double focale, double k1, double k2, double cercle) {
        this(type, focale, k1, k2, cercle, 0, 0);
    }

    /** Vrai si l'image est un disque qui ne remplit pas la photo. */
    boolean circulaire() {
        return cercle < SANS_CERCLE;
    }

    /** Même disque image, autre hypothèse d'optique. Un objectif classique n'a pas de disque. */
    Objectif essayer(Type nouveau, double nouvelleFocale) {
        return nouveau == Type.RECTILIGNE ? new Objectif(nouvelleFocale, 0, 0)
                : new Objectif(nouveau, nouvelleFocale, 0, 0, cercle, dx, dy);
    }

    /**
     * Faux si le bord du disque regarderait à plus de 115° de l'axe. Près de 180°, tout le bord se
     * replierait sur une seule direction et n'importe quels points sembleraient se correspondre.
     */
    boolean plausible() {
        if (focale < 0.1 || focale > 20) return false;
        if (!circulaire()) return true;
        double z = rayon(dx + cercle, dy)[2];
        return type != Type.RECTILIGNE && z > Math.cos(Math.toRadians(115)) && z < Math.cos(Math.toRadians(50));
    }

    /** Paramètres ajustables, dans l'ordre : focale, k1, k2, dx, dy. */
    double[] parametres() {
        return new double[]{focale, k1, k2, dx, dy};
    }

    /** Même type, avec les paramètres ajustés par l'optimisation. */
    Objectif avec(double[] p) {
        return new Objectif(type, p[0], p[1], p[2], cercle, p[3], p[4]);
    }

    /** Direction (unitaire) visée par le point (u, v), mesuré depuis le centre de la photo. */
    double[] rayon(double u, double v) {
        u -= dx;
        v -= dy;
        double r = Math.sqrt(u * u + v * v);
        if (r < 1e-12) return new double[]{0, 0, 1};
        double angle = type.angle(ideal(r) / focale), s = Math.sin(angle) / r;
        return new double[]{u * s, v * s, Math.cos(angle)};
    }

    /** Angle couvert par le grand côté de la photo, ou par le disque image d'un fisheye circulaire. */
    double angleDeVue() {
        return Math.toDegrees(2 * type.angle(ideal(Math.min(0.5, cercle)) / focale));
    }

    /** Plus grand angle, en radians, entre l'axe optique et un point d'une photo de cette taille ; un peu large. */
    double demiAngle(int largeur, int hauteur) {
        double cote = Math.max(largeur, hauteur), coin = Math.hypot(largeur / cote / 2 + Math.abs(dx), hauteur / cote / 2 + Math.abs(dy)), max = 0;
        if (circulaire()) coin = Math.min(coin, cercle);
        for (int k = 1; k <= 32; k++) max = Math.max(max, type.angle(ideal(coin * k / 32) / focale));      // la distorsion peut replier les coins
        return Math.min(Math.PI, 1.02 * max + 0.002);
    }

    /**
     * Table inverse : rapport entre rayon mesuré et rayon idéal, indexé par le carré du rayon idéal.
     * Hors de la table, le point est en dehors de la photo.
     */
    Inverse inverse() {
        int n = 4096;
        double rMax = 0;                     // demi-diagonale maximale : √2/2, avec un peu de marge
        for (double r = 0; r <= Math.min(0.75, cercle); r += 0.0005) {
            if (1 + 3 * k1 * r * r + 5 * k2 * r * r * r * r <= 0.05) break;
            rMax = r;
        }
        double idealMax = ideal(rMax), pas = idealMax * idealMax / (n - 1);
        float[] rapports = new float[n + 1];
        rapports[0] = 1;
        for (int i = 1; i < n; i++) {
            double cible = Math.sqrt(i * pas), bas = 0, haut = rMax;
            for (int k = 0; k < 45; k++) {
                double milieu = (bas + haut) / 2;
                if (ideal(milieu) < cible) bas = milieu;
                else haut = milieu;
            }
            rapports[i] = (float) (bas / cible);
        }
        rapports[n] = rapports[n - 1];
        return new Inverse(rapports, 1 / pas, n - 1);
    }

    private double ideal(double r) {
        return r * (1 + r * r * (k1 + r * r * k2));
    }

    /** Correction de la distorsion calculée d'avance, lue par interpolation pour chaque pixel du rendu. */
    record Inverse(float[] rapports, double echelle, int limite) {
        /** Rapport à appliquer, ou -1 si le point est hors de la photo. */
        double rapport(double ideal2) {
            double t = ideal2 * echelle;
            if (!(t < limite)) return -1;
            int i = (int) t;
            return rapports[i] + (t - i) * (rapports[i + 1] - rapports[i]);
        }
    }
}
