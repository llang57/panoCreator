package pano;

/**
 * Même détail pointé à la main sur deux photos. Les coordonnées partent du centre
 * de la photo (désignée par {@link Photo#id}) et sont rapportées à son grand côté, comme dans {@link Objectif}.
 */
record PointControle(String photoA, double ua, double va, String photoB, double ub, double vb) {

    static final double TOLERANCE = 3e-4;               // un demi-pixel des photos réduites

    /** Vrai si le point relie ces deux photos, dans un sens ou dans l'autre. */
    boolean concerne(String x, String y) {
        return photoA.equals(x) && photoB.equals(y) || photoA.equals(y) && photoB.equals(x);
    }

    /** Le même détail, retrouvé par un autre calcul : la carte graphique ou un autre système décalent un peu les points. */
    boolean memeDetail(PointControle p) {
        return concerne(p.photoA, p.photoB) && proches(sur(p.photoA), p.sur(p.photoA)) && proches(sur(p.photoB), p.sur(p.photoB));
    }

    private static boolean proches(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) < TOLERANCE && Math.abs(a[1] - b[1]) < TOLERANCE;
    }

    /** Coordonnées {u, v} sur la photo demandée. */
    double[] sur(String photo) {
        return photoA.equals(photo) ? new double[]{ua, va} : new double[]{ub, vb};
    }
}
