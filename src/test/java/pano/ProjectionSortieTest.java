package pano;

import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.javacpp.indexer.UShortIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectionSortieTest {

    private static final int L = 1024, H = 512;

    /** Sphère dont chaque pixel contient sa colonne et sa ligne : on lit donc d'où vient chaque point converti. */
    private static RenduSpherique.Resultat reperes() {
        Mat image = new Mat(H, L, CV_16UC3), masque = new Mat(H, L, CV_8U, Scalar.all(255));
        try (UShortIndexer p = image.createIndexer()) {
            for (int y = 0; y < H; y++) for (int x = 0; x < L; x++) p.put(y, x, new int[]{32 * x, 64 * y, 0});
        }
        return new RenduSpherique.Resultat(image, masque, 1);
    }

    private static double[] versSphere(ProjectionSortie p, double x, double y) {
        double[] d = new double[2];
        p.versSphere(x, y, d);
        return new double[]{Math.toDegrees(d[0]), Math.toDegrees(d[1])};
    }

    /** Le clic qui choisit le centre doit désigner ce que l'image montre à cet endroit. */
    @ParameterizedTest
    @EnumSource
    void imageEtClicConcordent(ProjectionSortie p) {
        try (var r = p.appliquer(reperes()); UShortIndexer lu = r.image().createIndexer()) {
            int l = r.image().cols(), h = r.image().rows();
            for (double u : new double[]{0.3, 0.45, 0.62, 0.8})
                for (double v : new double[]{0.35, 0.44, 0.6, 0.7}) {
                    int x = (int) (u * l), y = (int) (v * h);
                    double[] attendu = p.versRendu((x + 0.5) / l, (y + 0.5) / h);
                    assertEquals(attendu[0] * L - 0.5, lu.get(y, x, 0) / 32.0, 0.6, p + " " + u + " " + v);
                    assertEquals(attendu[1] * H - 0.5, lu.get(y, x, 1) / 64.0, 0.6, p + " " + u + " " + v);
                }
        }
    }

    /** Une droite de l'espace, ici le haut d'un mur situé devant, reste droite dans l'image plane. */
    @Test
    void laProjectionPlaneGardeLesDroites() {
        for (double x : new double[]{-1.5, -0.4, 0, 1.2}) {
            double[] d = versSphere(ProjectionSortie.PLANE, x, -0.7);
            double lon = Math.toRadians(d[0]), lat = Math.toRadians(d[1]);
            assertEquals(-0.7, Math.tan(lat) / Math.cos(lon), 1e-9);      // hauteur du point sur le mur z = 1
        }
    }

    @Test
    void lesPlanetesSontCentreesSurLeSolOuLeCiel() {
        assertEquals(90, versSphere(ProjectionSortie.PLANETE, 0, 0)[1], 1e-9);
        assertEquals(-90, versSphere(ProjectionSortie.TUNNEL, 0, 0)[1], 1e-9);
        assertArrayEquals(new double[]{0, 0}, versSphere(ProjectionSortie.PLANETE, 0, -2), 1e-9);     // centre en haut
        assertArrayEquals(new double[]{0, 0}, versSphere(ProjectionSortie.TUNNEL, 0, 2), 1e-9);       // centre en bas
        assertArrayEquals(new double[]{90, 0}, versSphere(ProjectionSortie.PLANETE, 2, 0), 1e-9);     // pas d'effet miroir
        assertArrayEquals(new double[]{90, 0}, versSphere(ProjectionSortie.TUNNEL, 2, 0), 1e-9);
    }

    @Test
    void signaleCeQuiSortDeLImage() {
        try (Mat masque = new Mat(H, L, CV_8U, Scalar.BLACK)) {
            try (UByteIndexer m = masque.createIndexer()) {               // 200° × 40°
                for (int y = H / 2 - H / 9; y < H / 2 + H / 9; y++)
                    for (int x = L / 2 - L * 100 / 360; x < L / 2 + L * 100 / 360; x++) m.put(y, x, 255);
            }
            assertEquals(0, ProjectionSortie.CYLINDRIQUE.perte(masque), 1e-9);
            assertEquals(0, ProjectionSortie.PANINI.perte(masque), 1e-9);
            assertEquals(0.35, ProjectionSortie.PLANE.perte(masque), 0.02);      // 130° gardés sur 200°
            for (var p : ProjectionSortie.POUR_SPHERE) assertEquals(0, p.perte(masque));
        }
    }

    /** Le raccord ±180° traverse le bas de la petite planète : aucune trace ne doit y apparaître. */
    @Test
    void neMontrePasLeRaccord() {
        Mat gris = new Mat(H, L, CV_8UC3, Scalar.all(120)), masque = new Mat(H, L, CV_8U, Scalar.all(255));
        try (var r = ProjectionSortie.PLANETE.appliquer(new RenduSpherique.Resultat(gris, masque, 1))) {
            double[] min = new double[1], max = new double[1];
            minMaxLoc(r.image().reshape(1), min, max, null, null, null);
            assertEquals(120, min[0]);
            assertEquals(120, max[0]);
            assertEquals(r.masque().total(), countNonZero(r.masque()));
        }
    }
}
