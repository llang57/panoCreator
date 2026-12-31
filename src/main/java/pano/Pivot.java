package pano;

import java.util.stream.IntStream;

/**
 * Fait tourner l'aperçu sous la souris sans refaire l'assemblage : à partir d'un petit rendu,
 * redessine l'image affichée comme elle sera après le geste.
 *
 * @param rendu      partie calculée de la sphère, équirectangulaire, telle qu'elle a servi à l'aperçu
 * @param zone       place de cette partie dans la sphère entière
 * @param projection celle de l'aperçu
 * @param cadre      partie affichée de l'image projetée : gauche, haut, largeur, hauteur, de 0 à 1
 */
record Pivot(Panorama.Niveau rendu, Fenetre.Zone zone, MiseAPlat projection, double[] cadre) {

    static final int LARGEUR = 1200;

    /** D'après la sphère entière. */
    Pivot(Panorama.Niveau rendu, MiseAPlat projection, double[] cadre) {
        this(rendu, Fenetre.Zone.ENTIERE, projection, cadre);
    }

    /** Un geste ne fait qu'une chose : un mouvement un peu oblique ne doit pas courber l'horizon. */
    enum Geste { TOURNER, BASCULER, PENCHER }

    /**
     * Orientation après un geste de {@code a} à {@code b}, positions dans l'image affichée, de 0 à 1.
     *
     * @param rapport largeur de l'image affichée divisée par sa hauteur
     */
    Cadrage glisser(Cadrage depart, double[] a, double[] b, Geste geste, double rapport) {
        if (geste == Geste.PENCHER && !projection.planete()) {
            double avant = Math.atan2(a[1] - 0.5, (a[0] - 0.5) * rapport), apres = Math.atan2(b[1] - 0.5, (b[0] - 0.5) * rapport);
            return depart.pencher(Math.toDegrees(tour(apres - avant)));
        }
        double[] p = direction(a), q = direction(b);
        // Une planète tourne autour de son centre, quel que soit le sens du geste.
        if (geste == Geste.BASCULER && !projection.planete()) return depart.basculer(Math.toDegrees(p[1] - q[1]));
        return depart.tourner(Math.toDegrees(tour(q[0] - p[0])));
    }

    /**
     * Plan qui passe par l'appareil et par la ligne tracée de {@code a} à {@code b} dans l'image affichée, par son vecteur
     * normal dans le repère du calage ; null si la ligne est trop courte ou plus couchée que droite.
     */
    double[] mur(Cadrage cadrage, double[] a, double[] b) {
        double[] n = Rotation.vectoriel(vecteur(direction(a)), vecteur(direction(b)));
        double taille = Math.sqrt(Rotation.scalaire(n, n));
        // Dans une vue étroite, une ligne courte suffit : elle y est aussi précise, et compte autant.
        double[] coins = Rotation.vectoriel(vecteur(direction(new double[]{0.5, 0})), vecteur(direction(new double[]{0.5, 1})));
        double assez = Math.sin(Math.toRadians(2)), agrandi = Math.max(1, assez / Math.max(1e-6, 0.05 * Math.sqrt(Rotation.scalaire(coins, coins))));
        if (projection.planete() || cadre[3] > 0.5) agrandi = 1;
        if (taille * agrandi < assez) return null;
        double[] repere = Rotation.appliquer(Rotation.transposee(cadrage.rotation()), n);
        double[] verticale = Rotation.appliquer(Rotation.transposee(cadrage.niveau()), new double[]{0, 1, 0});
        return Math.abs(Rotation.scalaire(repere, verticale)) > taille * Math.sqrt(0.5) ? null
                : new double[]{agrandi * repere[0], agrandi * repere[1], agrandi * repere[2]};
    }

    /** Direction, dans le repère du calage, de ce qu'on voit en ce point de l'image affichée. */
    double[] vise(Cadrage cadrage, double[] point) {
        return Rotation.appliquer(Rotation.transposee(cadrage.rotation()), vecteur(direction(point)));
    }

    /** Point de l'image affichée où se voit cette direction du repère du calage ; null si la projection ne la montre pas. */
    double[] place(Cadrage cadrage, double[] vise) {
        double[] d = Rotation.appliquer(cadrage.rotation(), vise);
        double[] p = projection.versImage(Math.atan2(d[0], d[2]), Math.asin(Math.clamp(d[1], -1, 1)));
        return p == null ? null : new double[]{(p[0] - cadre[0]) / cadre[2], (p[1] - cadre[1]) / cadre[3]};
    }

    private static double[] vecteur(double[] d) {
        double cos = Math.cos(d[1]);
        return new double[]{cos * Math.sin(d[0]), Math.sin(d[1]), cos * Math.cos(d[0])};
    }

    /** Longitude et latitude, en radians, du point de l'image affichée. */
    private double[] direction(double[] point) {
        double[] r = projection.versRendu(cadre[0] + cadre[2] * point[0], cadre[1] + cadre[3] * point[1]);
        return new double[]{(r[0] - 0.5) * 2 * Math.PI, (r[1] - 0.5) * Math.PI};
    }

    private static double tour(double angle) {
        return Math.IEEEremainder(angle, 2 * Math.PI);
    }

    /** Pixels 0xAARRGGBB de l'image affichée après une rotation. */
    int[] dessiner(double[] rotation, int l, int h) {
        int[] sortie = new int[l * h];
        double[] inverse = Rotation.transposee(rotation);
        IntStream.range(0, h).parallel().forEach(j -> {
            double[] point = new double[2];
            for (int i = 0; i < l; i++) {
                point[0] = (i + 0.5) / l;
                point[1] = (j + 0.5) / h;
                double[] d = direction(point);
                double[] v = Rotation.appliquer(inverse, vecteur(d));
                double x = (Math.atan2(v[0], v[2]) / (2 * Math.PI) + 0.5 - zone.gauche()) / (zone.droite() - zone.gauche());
                double y = (Math.asin(Math.clamp(v[1], -1, 1)) / Math.PI + 0.5 - zone.haut()) / (zone.bas() - zone.haut());
                sortie[j * l + i] = x < 0 || y < 0 || x > 1 || y > 1 ? Panorama.NOIR
                        : Panorama.lire(rendu, x * rendu.largeur() - 0.5, y * rendu.hauteur() - 0.5, zone.gauche() == 0 && zone.droite() == 1);
            }
        });
        return sortie;
    }
}
