package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.DoubleBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

class MosaiquePlateTest {

    private static final int L = 700, H = 500;

    /** Photo prise devant le point (x, y) de la scène, l'appareil un peu incliné, avec un gain de luminosité. */
    private static Mat photo(Mat scene, double x, double y, double rx, double ry, double rz, double gain) {
        double f = 700;
        double[] r = Rotation.exponentielle(Math.toRadians(rx), Math.toRadians(ry), Math.toRadians(rz));
        double[] m = Rotation.produit(new double[]{f, 0, x, 0, f, y, 0, 0, 1},
                Rotation.produit(r, new double[]{1 / f, 0, -L / 2.0 / f, 0, 1 / f, -H / 2.0 / f, 0, 0, 1}));
        Mat h = new Mat(3, 3, CV_64F), image = new Mat();
        h.<DoubleBuffer>createBuffer().put(m);
        warpPerspective(scene, image, h, new Size(L, H), INTER_LINEAR | WARP_INVERSE_MAP, BORDER_REFLECT, Scalar.BLACK);
        image.convertTo(image, CV_8U, gain, 0);
        return image;
    }

    @Test
    void reunitUneSurfacePlatePhotographieeEnMarchant(@TempDir Path dossier) throws Exception {
        Mat scene = PanoramaStitcherTest.scene(11);
        Mat grande = new Mat();
        resize(scene, grande, new Size(2000, 1000), 0, 0, INTER_CUBIC);
        List<Mat> photos = List.of(photo(grande, 360, 290, 2, -3, 1, 1), photo(grande, 800, 300, -3, 2, -2, 0.85), photo(grande, 1240, 285, 3, 3, 1.5, 0.95),
                photo(grande, 1640, 295, -2, -2, 0, 0.9), photo(grande, 370, 670, 1, 3, -1, 0.9), photo(grande, 810, 690, 3, -1, 2, 1),
                photo(grande, 1230, 675, -2, 2, -2, 0.85), photo(grande, 1630, 680, 2, -3, 1, 0.95));
        ImageService images = new ImageService();
        Path source = Files.createDirectory(dossier.resolve("mur"));
        for (int i = 0; i < photos.size(); i++) images.enregistrer(photos.get(i), source.resolve(i + ".png"));

        List<Photo> lues = new java.util.ArrayList<>();
        for (int i = 0; i < photos.size(); i++) lues.addAll(images.importer(source.resolve(i + ".png")));
        verifierLesMorceaux(images, lues);

        // Reconnue sans rien demander, assemblée en entier, à la taille des photos.
        String message = new Assemblage(images, new PanoramaStitcher()).traiter(source, Enregistrement.Format.PNG, false, (m, f) -> { });
        assertTrue(message.startsWith("Image enregistrée"), message);
        assertFalse(message.contains("non raccordées"), message);
        try (Mat image = images.charger(dossier.resolve("mur.png"))) {
            assertTrue(image.cols() > 1750 && image.cols() < 2100, "largeur " + image.cols());
            assertTrue(image.rows() > 760 && image.rows() < 1000, "hauteur " + image.rows());
            // Sans déformation ni changement d'échelle : un grand morceau se retrouve tel quel dans la scène.
            Mat ressemblance = new Mat();
            Mat morceau = new Mat(image, new org.bytedeco.opencv.opencv_core.Rect(image.cols() / 2 - 300, image.rows() / 2 - 200, 600, 400));
            matchTemplate(grande, morceau, ressemblance, TM_CCOEFF_NORMED);
            double[] max = new double[1];
            minMaxLoc(ressemblance, new double[1], max, null, null, null);
            assertTrue(max[0] > 0.8, "ressemblance " + max[0]);
        }
    }

    /** Calculée par petits morceaux ou d'un coup, la même image. */
    private static void verifierLesMorceaux(ImageService images, List<Photo> photos) throws Exception {
        Projet v = Projet.vierge(photos, Enregistrement.parDefaut(Enregistrement.Format.PNG));
        Projet p = new Projet(v.photos(), MainView.Type.PLAT, v.points(), v.ecartes(), v.exclues(), v.positions(), v.masques(), v.objectifs(), v.cadrage(), v.reperes(),
                true, v.projectionPanorama(), v.projectionSphere(), v.reglages(), v.tons(), false, v.enregistrement(), null);
        Suivi muet = (m, f) -> { };
        Assemblage a = new Assemblage(images, new PanoramaStitcher());
        var demande = new Assemblage.Demande(p, photos, false);
        var apercu = a.calculer(demande, muet);
        Fenetre place = Assemblage.placeDetaillee(apercu, demande, p.enregistrement(), false);
        assertEquals(apercu.detail()[0], place.l(), 4);
        try (var tout = a.grande(apercu, demande, place, false, muet); var parties = a.grande(apercu, demande, place, false, muet);
             Mat attendue = tout.bande(0, place.h()); Mat obtenue = parties(parties); Mat ecart = new Mat()) {
            absdiff(attendue, obtenue, ecart);
            assertTrue(mean(ecart).get(0) < 0.1, "écart moyen " + mean(ecart).get(0));
            threshold(ecart.reshape(1), ecart, 4, 255, THRESH_BINARY);
            assertTrue(countNonZero(ecart) < 0.002 * ecart.total(), "pixels différents : " + countNonZero(ecart) + " sur " + ecart.total());
        }
    }

    private static Mat parties(GrandeImage image) throws Exception {
        image.cote = 480;
        Mat haut = image.bande(0, 512), bas = image.bande(512, image.hauteur() - 512), tout = new Mat();
        vconcat(haut, bas, tout);
        return tout;
    }

    @Test
    void boucheLesFentesMaisPasLesTrous() {
        Mat image = new Mat(500, 1000, CV_8UC3, new Scalar(90, 120, 150, 0)), masque = new Mat(500, 1000, CV_8U, Scalar.all(255));
        for (int[] r : new int[][]{{300, 100, 200, 3}, {0, 250, 40, 3}, {980, 250, 20, 3}, {600, 300, 80, 80}}) {
            var zone = new org.bytedeco.opencv.opencv_core.Rect(r[0], r[1], r[2], r[3]);
            new Mat(image, zone).put(Scalar.BLACK);
            new Mat(masque, zone).put(Scalar.BLACK);
        }
        assertEquals(2, Bouchage.boucher(image, masque, true));      // celle du bord fait le tour : une seule
        assertEquals(80 * 80, 500 * 1000 - countNonZero(masque));
        for (int[] p : new int[][]{{400, 101}, {5, 251}, {990, 251}})
            assertEquals(120, image.ptr(p[1], p[0]).get(1) & 0xFF, 3, "en " + p[0]);
        assertEquals(0, image.ptr(340, 640).get(1));
        // Mêmes trous à une autre taille : l'aperçu annonce ce que donnera l'enregistrement.
        Mat grand = new Mat(), grandMasque = new Mat(), profonde = new Mat();
        new Mat(masque, new org.bytedeco.opencv.opencv_core.Rect(300, 100, 200, 3)).put(Scalar.BLACK);
        resize(masque, grandMasque, new Size(5000, 2500), 0, 0, INTER_NEAREST);
        resize(image, grand, new Size(5000, 2500), 0, 0, INTER_NEAREST);
        grand.convertTo(profonde, CV_16U, 257, 0);
        assertEquals(1, Bouchage.boucher(profonde, grandMasque, false));
    }
}
