package pano;

/**
 * Même détail pointé à la main sur deux photos. Les coordonnées partent du centre
 * de la photo (désignée par {@link Photo#id}) et sont rapportées à son grand côté, comme dans {@link Objectif}.
 */
record PointControle(String photoA, double ua, double va, String photoB, double ub, double vb) {

    boolean concerne(String x, String y) {
        return photoA.equals(x) && photoB.equals(y) || photoA.equals(y) && photoB.equals(x);
    }

    /** Coordonnées {u, v} sur la photo demandée. */
    double[] sur(String photo) {
        return photoA.equals(photo) ? new double[]{ua, va} : new double[]{ub, vb};
    }
}
