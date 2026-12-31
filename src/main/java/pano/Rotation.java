package pano;

/** Calcul vectoriel 3D minimal. Les matrices 3×3 sont rangées par lignes dans un double[9]. */
final class Rotation {

    private Rotation() {
    }

    /** Rotation nulle. */
    static double[] identite() {
        return new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
    }

    /** Produit a × b : applique b, puis a. */
    static double[] produit(double[] a, double[] b) {
        double[] c = new double[9];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                c[3 * i + j] = a[3 * i] * b[j] + a[3 * i + 1] * b[3 + j] + a[3 * i + 2] * b[6 + j];
        return c;
    }

    /** Transposée, qui est aussi la rotation inverse. */
    static double[] transposee(double[] a) {
        return new double[]{a[0], a[3], a[6], a[1], a[4], a[7], a[2], a[5], a[8]};
    }

    /** Vecteur v tourné par m. */
    static double[] appliquer(double[] m, double[] v) {
        return new double[]{m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
                m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
                m[6] * v[0] + m[7] * v[1] + m[8] * v[2]};
    }

    /** Produit scalaire. */
    static double scalaire(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    /** Produit vectoriel. */
    static double[] vectoriel(double[] a, double[] b) {
        return new double[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    /** Vecteur de même direction et de longueur 1. */
    static double[] unitaire(double[] a) {
        double n = Math.sqrt(scalaire(a, a));
        return new double[]{a[0] / n, a[1] / n, a[2] / n};
    }

    /** Rotation d'axe w et d'angle |w| (formule de Rodrigues). */
    static double[] exponentielle(double x, double y, double z) {
        double angle = Math.sqrt(x * x + y * y + z * z);
        if (angle < 1e-12) return identite();
        double s = Math.sin(angle), c = Math.cos(angle), t = 1 - c;
        x /= angle;
        y /= angle;
        z /= angle;
        return new double[]{t * x * x + c, t * x * y - s * z, t * x * z + s * y,
                t * x * y + s * z, t * y * y + c, t * y * z - s * x,
                t * x * z - s * y, t * y * z + s * x, t * z * z + c};
    }

    /** Rotation qui amène les directions b1, b2 sur a1, a2 ; null si elles sont presque alignées. */
    static double[] depuisDeuxPaires(double[] a1, double[] a2, double[] b1, double[] b2) {
        double[] na = vectoriel(a1, a2), nb = vectoriel(b1, b2);
        if (scalaire(na, na) < 1e-6 || scalaire(nb, nb) < 1e-6) return null;
        double[] a = repere(a1, a2, na), b = repere(b1, b2, nb);
        return produit(a, transposee(b));
    }

    /** Repère orthonormé en colonnes : bissectrice, normale, complément. */
    private static double[] repere(double[] v1, double[] v2, double[] normale) {
        double[] x = unitaire(new double[]{v1[0] + v2[0], v1[1] + v2[1], v1[2] + v2[2]});
        double[] n = unitaire(normale), y = vectoriel(n, x);
        return new double[]{x[0], n[0], y[0], x[1], n[1], y[1], x[2], n[2], y[2]};
    }

    /** Vecteur propre associé à la plus petite valeur propre d'une matrice symétrique 3×3 (Jacobi). */
    static double[] plusPetitVecteurPropre(double[] symetrique) {
        double[] a = symetrique.clone(), v = identite();
        for (int tour = 0; tour < 50; tour++)
            for (int p = 0; p < 2; p++)
                for (int q = p + 1; q < 3; q++) {
                    if (Math.abs(a[3 * p + q]) < 1e-15) continue;
                    double angle = 0.5 * Math.atan2(2 * a[3 * p + q], a[4 * q] - a[4 * p]);
                    double[] j = identite();
                    j[4 * p] = j[4 * q] = Math.cos(angle);
                    j[3 * p + q] = Math.sin(angle);
                    j[3 * q + p] = -Math.sin(angle);
                    a = produit(transposee(j), produit(a, j));
                    v = produit(v, j);
                }
        int m = 0;
        for (int i = 1; i < 3; i++) if (a[4 * i] < a[4 * m]) m = i;
        return new double[]{v[m], v[3 + m], v[6 + m]};
    }
}
