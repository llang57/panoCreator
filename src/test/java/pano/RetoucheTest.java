package pano;

import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.javacpp.indexer.UShortIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

class RetoucheTest {

    private static final int L = 1024, H = 512;

    static {
        BibliothequesNatives.sansFenetresOpenCv();
    }

    /** Sphère dont la couleur change doucement avec la direction, avec un trou noir au sol. */
    private static RenduSpherique.Resultat sphere(Cadrage cadrage, double trou) {
        Mat image = new Mat(H, L, CV_8UC3), masque = new Mat(H, L, CV_8U);
        ByteBuffer pixels = image.createBuffer(), presence = masque.createBuffer();
        double[] inverse = Rotation.transposee(cadrage.rotation());
        for (int y = 0; y < H; y++)
            for (int x = 0; x < L; x++) {
                double lon = ((x + 0.5) / L - 0.5) * 2 * Math.PI, lat = ((y + 0.5) / H - 0.5) * Math.PI;
                double[] d = Rotation.appliquer(inverse, new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)});
                boolean vide = Math.toDegrees(Math.acos(Math.clamp(d[1], -1, 1))) < trou;
                for (int c = 0; c < 3; c++) pixels.put(3 * (y * L + x) + c, (byte) (vide ? 0 : 128 + 60 * d[c]));
                presence.put(y * L + x, (byte) (vide ? 0 : 255));
            }
        return new RenduSpherique.Resultat(image, masque, 1);
    }

    private static int[] couleur(Mat image, int x, int y) {
        try (UByteIndexer p = image.createIndexer()) {
            return new int[]{p.get(y, x, 0), p.get(y, x, 1), p.get(y, x, 2)};
        }
    }

    @Test
    void remettreLeSolSansLeToucherNeChangeRien() {
        for (Cadrage c : new Cadrage[]{Cadrage.NEUTRE, Cadrage.NEUTRE.centrer(0.7, 0.3, false).pencher(20)}) {
            var rendu = sphere(c, 0);
            Mat avant = rendu.image().clone();
            Retouche place = Retouche.sous(c);
            Mat sol = place.extraire(rendu, c, 700);
            int[] milieu = couleur(sol, 350, 350), bas = couleur(rendu.image(), L / 2, H - 1);
            for (int k = 0; k < 3; k++) assertEquals(bas[k], milieu[k], 3, "le milieu de l'image est sous l'appareil");
            // L'avant du panorama est en haut de l'image, et sa droite à droite.
            int[] haut = couleur(sol, 350, 0), avantBas = couleur(rendu.image(), L / 2, H * 3 / 4);
            int[] droite = couleur(sol, 699, 350), droiteBas = couleur(rendu.image(), L * 3 / 4, H * 3 / 4);
            for (int k = 0; k < 3; k++) {
                assertEquals(avantBas[k], haut[k], 3);
                assertEquals(droiteBas[k], droite[k], 3);
            }
            var pose = place.poser(rendu, c, sol);
            Mat ecart = new Mat();
            absdiff(avant, pose.image(), ecart);
            assertTrue(maximum(ecart) <= 4, "écart " + maximum(ecart));
        }
    }

    @Test
    void laRetoucheSuitLePanoramaEtBoucheLeTrou() {
        var rendu = sphere(Cadrage.NEUTRE, 15);
        Retouche place = Retouche.sous(Cadrage.NEUTRE);
        Mat sol = place.extraire(rendu, Cadrage.NEUTRE, 700);
        // Le trou a un rayon de 15°, soit 94 pixels sur cette vue de 90°.
        circle(sol, new Point(350, 350), 110, new Scalar(10, 200, 30, 0), -1, LINE_8, 0);
        // Le centre a été changé entre-temps.
        Cadrage autre = Cadrage.NEUTRE.centrer(0.4, 0.8, false);
        var tourne = sphere(autre, 15);
        assertTrue(countNonZeroZone(tourne.masque()) > 0);
        var pose = place.poser(tourne, autre, sol);
        assertEquals(1, pose.couverture(), 1e-9);
        double[] d = Rotation.appliquer(autre.rotation(), new double[]{0, 1, 0});
        int x = (int) ((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * L), y = (int) ((Math.asin(d[1]) / Math.PI + 0.5) * H);
        assertArrayEquals(new int[]{10, 200, 30}, couleur(pose.image(), x, y));
        // Sur une partie de l'image, comme dans les grandes images calculées par morceaux.
        var tout = sphere(autre, 15);
        Fenetre f = new Fenetre(L, H, x - 100, y - 60, 160, 90);
        var zone = new org.bytedeco.opencv.opencv_core.Rect(f.x(), f.y(), f.l(), f.h());
        var partie = place.poser(new RenduSpherique.Resultat(new Mat(tout.image(), zone).clone(), new Mat(tout.masque(), zone).clone(), 1, 0, f), autre, sol);
        Mat ecart = new Mat();
        absdiff(partie.image(), new Mat(pose.image(), zone), ecart);
        assertTrue(TelephotoTest.maximum(ecart) <= 1, "écart " + TelephotoTest.maximum(ecart));
        assertEquals(0, countNonZero(new Mat(partie.masque().size(), CV_8U, Scalar.all(255))) - countNonZero(partie.masque()));
        // Même image en 16 bits.
        var fin = sphere(autre, 15);
        Mat seize = new Mat();
        fin.image().convertTo(seize, CV_16U, 257, 0);
        place.poser(new RenduSpherique.Resultat(seize, fin.masque(), 1), autre, sol);
        try (UShortIndexer p = seize.createIndexer()) {
            assertEquals(200 * 257, p.get(y, x, 1));
        }
    }

    /** Chaque face regarde du bon côté, dans le sens des logiciels de visite virtuelle. */
    @Test
    void decoupeLesSixFacesDuCube() {
        Mat sphere = sphere(Cadrage.NEUTRE, 0).image();
        int n = 301;
        // Direction {x à droite, y en bas, z devant} au milieu de la face, puis vers son bord droit et son bord bas.
        double[][][] attendu = {{{0, 0, 1}, {1, 0, 0}, {0, 1, 0}}, {{0, 0, -1}, {-1, 0, 0}, {0, 1, 0}}, {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}},
                {{-1, 0, 0}, {0, 0, 1}, {0, 1, 0}}, {{0, -1, 0}, {1, 0, 0}, {0, 0, 1}}, {{0, 1, 0}, {1, 0, 0}, {0, 0, -1}}};
        for (Assemblage.Face f : Assemblage.Face.values()) {
            Mat face = Retouche.vue(sphere, f.versSphere, n);
            double[][] a = attendu[f.ordinal()];
            int[] milieu = couleur(face, n / 2, n / 2), droite = couleur(face, n - 1, n / 2), bas = couleur(face, n / 2, n - 1);
            for (int c = 0; c < 3; c++) {
                assertEquals(128 + 60 * a[0][c], milieu[c], 3, f + " milieu");
                assertEquals(128 + 60 * (a[0][c] + a[1][c]) / Math.sqrt(2), droite[c], 3, f + " à droite");
                assertEquals(128 + 60 * (a[0][c] + a[2][c]) / Math.sqrt(2), bas[c], 3, f + " en bas");
            }
        }
        assertEquals("visite.v2_f.jpg", Assemblage.Face.DEVANT.fichier(java.nio.file.Path.of("visite.v2.jpg")).getFileName().toString());
    }

    /** Un nouveau calage a tourné de {@code r} : les photos comme la retouche. */
    @Test
    void suitUnNouveauCalage() {
        double[] r = Rotation.exponentielle(0.2, -0.4, 0.1);
        Cadrage c = Cadrage.NEUTRE.centrer(0.2, 0.6, false);
        double[] avant = Rotation.produit(c.rotation(), Retouche.sous(c).rotation());
        double[] apres = Rotation.produit(c.apres(r).rotation(), Retouche.sous(c).apres(r).rotation());
        assertArrayEquals(avant, apres, 1e-9);
    }

    private static int countNonZeroZone(Mat masque) {
        return (int) masque.total() - countNonZero(masque);
    }

    private static int maximum(Mat image) {
        try (Mat plat = image.reshape(1); var min = new org.bytedeco.javacpp.DoublePointer(1); var max = new org.bytedeco.javacpp.DoublePointer(1)) {
            minMaxLoc(plat, min, max, null, null, null);
            return (int) max.get();
        }
    }
}
