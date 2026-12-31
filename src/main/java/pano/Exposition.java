package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Size;

import java.util.ArrayList;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_imgproc.INTER_AREA;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

/**
 * Corrections de luminosité : un gain par photo et par canal, et un vignettage par objectif.
 *
 * @param gains       logarithme du gain, [photo][canal BGR]
 * @param vignettages coefficients de r² et r⁴ dans le logarithme de la correction, par photo
 */
record Exposition(double[][] gains, double[][] vignettages) {

    /** Coefficients d'assombrissement des bords de la photo. */
    double[] vignettage(int photo) {
        return vignettages[photo];
    }

    private static final int COTE = 200;

    /** Compare les photos là où elles se recouvrent, en ignorant ombres bouchées et zones brûlées. */
    static Exposition estimer(List<Mat> photos, AlignementSpherique.Resultat alignement) {
        int n = photos.size();
        List<Mesure> mesures = new ArrayList<>();
        try (PointerScope memoire = new PointerScope()) {
            UByteIndexer[] pixels = new UByteIndexer[n];
            Projection[] projections = new Projection[n];
            for (int i = 0; i < n; i++) {
                if (alignement.rotations()[i] == null) continue;
                Mat p = photos.get(i), petite = new Mat();
                double e = (double) COTE / Math.max(p.cols(), p.rows());
                resize(p, petite, new Size(Math.max(1, (int) (p.cols() * e)), Math.max(1, (int) (p.rows() * e))), 0, 0, INTER_AREA);
                pixels[i] = petite.createIndexer();
                projections[i] = new Projection(alignement.objectif(i), alignement.rotations()[i], petite.cols(), petite.rows());
            }
            double pas = Math.min(2, alignement.optiques().stream().mapToDouble(Objectif::angleDeVue).min().orElse(50) / 25);
            double[] point = new double[3];
            for (double lat = -90 + pas / 2; lat < 90; lat += pas) {
                double pasLon = pas / Math.max(0.02, Math.cos(Math.toRadians(lat)));
                for (double lon = -180; lon < 180; lon += pasLon) {
                    double la = Math.toRadians(lat), lo = Math.toRadians(lon);
                    double x = Math.cos(la) * Math.sin(lo), y = Math.sin(la), z = Math.cos(la) * Math.cos(lo);
                    Mesure reference = null;
                    for (int i = 0; i < n; i++) {
                        if (projections[i] == null || !projections[i].proche(x, y, z) || !projections[i].projeter(x, y, z, point)) continue;
                        int px = (int) point[0], py = (int) point[1];
                        double[] logs = new double[3];
                        boolean utilisable = true;
                        for (int c = 0; c < 3; c++) {
                            int valeur = pixels[i].get(py, px, c);
                            utilisable &= valeur > 12 && valeur < 243;
                            logs[c] = Math.log(Math.max(1, valeur));
                        }
                        if (!utilisable) continue;
                        Mesure m = new Mesure(i, -1, logs, point[2], 0);
                        if (reference == null) reference = m;
                        else mesures.add(new Mesure(reference.i, i, new double[]{reference.ecart[0] - logs[0],
                                reference.ecart[1] - logs[1], reference.ecart[2] - logs[2]},
                                reference.r2i, m.r2i));
                    }
                }
            }
        }
        // Inconnues : gains des trois canaux de chaque photo, puis deux coefficients de vignettage par objectif.
        int[] groupes = alignement.groupes();
        int optiques = alignement.objectifs().length, taille = 3 * n + 2 * optiques;
        double[] x = new double[taille];
        for (int tour = 0; tour < 8; tour++) {               // moindres carrés repondérés
            double[][] h = new double[taille][taille];
            double[] g = new double[taille];
            for (int k = 0; k < 3 * n; k++) h[k][k] = 0.02 * (1 + mesures.size() / (double) n);
            for (int k = 3 * n; k < taille; k++) h[k][k] = 0.002 * (1 + mesures.size());
            for (Mesure m : mesures)
                for (int c = 0; c < 3; c++) {
                    int vi = 3 * n + 2 * groupes[m.i], vj = 3 * n + 2 * groupes[m.j];
                    int[] col = {3 * m.i + c, 3 * m.j + c, vi, vi + 1, vj, vj + 1};
                    double[] d = {1, -1, m.r2i, m.r2i * m.r2i, -m.r2j, -m.r2j * m.r2j};
                    double e = m.ecart[c];
                    for (int p = 0; p < 6; p++) e += x[col[p]] * d[p];
                    double poids = tour == 0 ? 1 : 1 / (1 + (e / 0.05) * (e / 0.05));
                    for (int p = 0; p < 6; p++) {
                        g[col[p]] -= poids * d[p] * m.ecart[c];
                        for (int q = 0; q < 6; q++) h[col[p]][col[q]] += poids * d[p] * d[q];
                    }
                }
            x = AlignementSpherique.Ajustement.resoudre(h, g, 0);
        }
        double[][] gains = new double[n][3], vignettages = new double[n][2];
        for (int i = 0; i < n; i++) {
            System.arraycopy(x, 3 * i, gains[i], 0, 3);
            System.arraycopy(x, 3 * n + 2 * groupes[i], vignettages[i], 0, 2);
        }
        return new Exposition(gains, vignettages);
    }

    /** Écart de logarithme entre deux photos vues au même endroit de la sphère. */
    private record Mesure(int i, int j, double[] ecart, double r2i, double r2j) {
    }
}
