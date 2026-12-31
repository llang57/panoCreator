package pano;

import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

/** Séries prises au téléobjectif : une petite partie de la sphère, très finement. */
class TelephotoTest {

    private static final Suivi MUET = (message, fraction) -> { };
    /** Photos de 6° de large. */
    static final Objectif TELE = new Objectif(0.5 / Math.tan(Math.toRadians(3)), 0, 0);
    static final int L = 1200, H = 800;

    /** Rangées de photos qui se recouvrent d'un bon tiers, avec un horizon à 3° sous le milieu. */
    static List<Mat> serie(int colonnes, int rangees) {
        int total = (int) (2 * Math.PI * TELE.focale() * L) / 64 * 64;
        double demiL = Math.toRadians(2 * colonnes + 3), demiH = Math.toRadians(1.3 * rangees + 2.5);
        int l = (int) (demiL / Math.PI * total), h = (int) (demiH / Math.PI * total);
        Mat scene = new Mat(h, l, CV_8UC3, Scalar.all(120));
        Random r = new Random(5);
        for (int k = 0; k < l * h / 500; k++) {
            int x = r.nextInt(l), y = r.nextInt(h), t = 3 + r.nextInt(14);
            Scalar c = new Scalar(40 + r.nextInt(180), 40 + r.nextInt(180), 40 + r.nextInt(180), 0);
            if (k % 2 == 0) rectangle(scene, new Rect(x, y, t, t), c, -1, LINE_8, 0);
            else circle(scene, new Point(x, y), t, c, -1, LINE_AA, 0);
        }
        List<Mat> photos = new ArrayList<>();
        for (int j = 0; j < rangees; j++)
            for (int i = 0; i < colonnes; i++) {
                double lon = 3.6 * (i - (colonnes - 1) / 2.0) + 0.2 * r.nextGaussian(), lat = 2.4 * (j - (rangees - 1) / 2.0) + 0.1 * r.nextGaussian();
                double[] pose = Rotation.produit(Rotation.exponentielle(0, Math.toRadians(lon), 0), Rotation.exponentielle(Math.toRadians(-lat), 0, 0));
                Mat mx = new Mat(H, L, CV_32F), my = new Mat(H, L, CV_32F), photo = new Mat();
                FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                for (int y = 0; y < H; y++)
                    for (int x = 0; x < L; x++) {
                        double[] d = Rotation.appliquer(pose, TELE.rayon((x + 0.5 - L / 2.0) / L, (y + 0.5 - H / 2.0) / L));
                        bx.put((float) (Math.atan2(d[0], d[2]) / (2 * Math.PI) * total + l / 2.0 - 0.5));
                        by.put((float) (Math.asin(d[1]) / Math.PI * total / 2 + h / 2.0 - 0.5));
                    }
                remap(scene, photo, mx, my, INTER_CUBIC, BORDER_REFLECT, Scalar.BLACK);
                photos.add(photo);
            }
        return photos;
    }

    static int[][] tailles(List<Mat> photos) {
        return photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
    }

    /** Une petite partie de la sphère doit garder tous ses détails, et l'image être la même que découpée dans la sphère entière. */
    @Test
    void neCalculeQueLaPartiePhotographiee() throws Exception {
        List<Mat> photos = serie(4, 3);
        SphereStitcher assembleur = new SphereStitcher();
        var calage = SphereStitcher.recentrer(assembleur.caler(photos, false, MUET));
        assertEquals(12, calage.alignement().utilisees().size());
        // Sans EXIF, une focale aussi longue ne se devine qu'à quelques pour cent près.
        assertEquals(6, calage.alignement().objectif(0).angleDeVue(), 0.5);
        double focale = calage.alignement().objectif(0).focale();

        var zone = SphereStitcher.zone(calage, Cadrage.NEUTRE, true);
        assertTrue(zone.droite() - zone.gauche() < 20 / 360.0 && zone.bas() - zone.haut() < 11 / 180.0, zone.toString());
        try (var rendu = assembleur.dessiner(photos::get, tailles(photos), calage, zone, 4096, false, MUET);
             Rect c = SphereStitcher.cadre(rendu, false, Cadrage.NEUTRE)) {
            assertEquals(1, (double) rendu.place().largeur() / (2 * Math.PI * focale * L), 0.01);      // rien n'est réduit
            assertEquals((3.6 * 3 + 6) * TELE.focale() / focale, 360.0 * c.width() / rendu.place().largeur(), 0.7);
            assertEquals(ecartType(photos.get(5)), ecartType(new Mat(rendu.image(), new Rect(rendu.image().cols() / 2 - 300, rendu.image().rows() / 2 - 200, 600, 400))), 6);
        }
        try (var partie = assembleur.dessiner(photos::get, tailles(photos), calage, zone, 1024, false, MUET)) {
            int largeur = partie.place().largeur();
            try (var entier = assembleur.dessiner(photos::get, tailles(photos), calage, largeur, MUET)) {
                Fenetre f = partie.place();
                Mat attendue = new Mat(entier.image(), new Rect(f.x(), f.y(), f.l(), f.h())), ecart = new Mat();
                absdiff(attendue, partie.image(), ecart);
                assertTrue(maximum(ecart) <= 3, "écart " + maximum(ecart));
            }
        }
        // Chaque projection ne garde elle aussi que la partie photographiée.
        for (ProjectionSortie p : ProjectionSortie.POUR_PANORAMA) {
            var plate = new MiseAPlat(p);
            try (var rendu = plate.appliquer(assembleur.apercu(calage, zone, 2048, MUET), Cadrage.NEUTRE, 2048)) {
                assertTrue(rendu.image().cols() > 1000 && rendu.image().cols() <= RenduSpherique.COTE_MAX, p + " " + rendu.image().cols());
                assertEquals(1, 1.0 * countNonZero(rendu.masque()) / rendu.masque().total(), 0.25, p.toString());
            }
        }
        // Le centre choisi reste au milieu de l'image.
        Cadrage centre = Cadrage.NEUTRE.centrer(0.5 + 2 / 360.0, 0.5, true);
        var tourne = SphereStitcher.orienter(calage, centre.rotation());
        var symetrique = SphereStitcher.zone(tourne, centre, true);
        assertEquals(1, symetrique.gauche() + symetrique.droite(), 1e-9);
        assertTrue(symetrique.droite() - symetrique.gauche() < 25 / 360.0);
    }

    static double maximum(Mat m) {
        try (DoublePointer min = new DoublePointer(1); DoublePointer max = new DoublePointer(1)) {
            minMaxLoc(m.reshape(1), min, max, null, null, null);
            return max.get();
        }
    }

    private static double ecartType(Mat m) {
        Mat moyenne = new Mat(), ecart = new Mat();
        meanStdDev(m, moyenne, ecart);
        return ecart.createIndexer().getDouble(0);
    }
}
