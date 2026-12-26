package pano;

import java.nio.file.Path;

/**
 * Même détail pointé à la main sur deux photos. Les coordonnées partent du centre
 * de la photo et sont rapportées à son grand côté, comme dans {@link Objectif}.
 */
record PointControle(Path photoA, double ua, double va, Path photoB, double ub, double vb) {

    boolean concerne(Path x, Path y) {
        return photoA.equals(x) && photoB.equals(y) || photoA.equals(y) && photoB.equals(x);
    }

    /** Coordonnées {u, v} sur la photo demandée. */
    double[] sur(Path photo) {
        return photoA.equals(photo) ? new double[]{ua, va} : new double[]{ub, vb};
    }
}
