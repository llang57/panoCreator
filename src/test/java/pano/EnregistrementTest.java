package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_LINEAR;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;
import static org.junit.jupiter.api.Assertions.*;

class EnregistrementTest {

    private final ImageService images = new ImageService();

    private static Enregistrement choix(Enregistrement.Format format, int qualite, Enregistrement.Compression compression,
                                        Enregistrement.Taille taille, int largeur) {
        return new Enregistrement(format, qualite, compression, true, taille, largeur, Enregistrement.Limites.ENTIERES);
    }

    @Test
    void laQualiteChangeLePoidsDuJpeg(@TempDir Path dossier) throws Exception {
        Mat scene = PanoramaStitcherTest.scene(1);
        long precedent = 0;
        for (int q : new int[]{50, 80, 100}) {
            Path fichier = dossier.resolve(q + ".jpg");
            images.enregistrer(scene, null, choix(Enregistrement.Format.JPEG, q, Enregistrement.Compression.NORMALE, Enregistrement.Taille.REELLE, 0), fichier);
            assertTrue(Files.size(fichier) > precedent * 1.2);
            precedent = Files.size(fichier);
        }
    }

    /** Une vue découpée n'est pas continue en mémoire : elle doit s'écrire sans copie, et sans perte. */
    @Test
    void lesCompressionsSontSansPerte(@TempDir Path dossier) throws Exception {
        Mat fine = new Mat();
        PanoramaStitcherTest.scene(1).convertTo(fine, CV_16U, 201, 7);
        try (Mat partie = new Mat(fine, new Rect(31, 17, 500, 300))) {
            for (var format : new Enregistrement.Format[]{Enregistrement.Format.TIFF, Enregistrement.Format.PNG}) {
                long brut = 0;
                for (var compression : Enregistrement.Compression.values()) {
                    Path fichier = dossier
                            .resolve(compression.name() + "." + format.extensions.getFirst());
                    images.enregistrer(partie, null, choix(format, 95, compression, Enregistrement.Taille.REELLE, 0), fichier);
                    try (Mat relue = images.charger(fichier)) {
                        assertEquals(CV_16UC3, relue.type());
                        assertEquals(0, norm(partie, relue, NORM_INF, new Mat()), format + " " + compression);
                    }
                    if (compression == Enregistrement.Compression.AUCUNE) brut = Files.size(fichier);
                    else assertTrue(Files.size(fichier) < brut, format + " " + compression);
                }
            }
        }
    }

    @Test
    void laTailleGardeLesProportionsSansAgrandir() {
        var ecran = choix(Enregistrement.Format.JPEG, 95, Enregistrement.Compression.NORMALE, Enregistrement.Taille.ECRAN, 0);
        assertArrayEquals(new int[]{3840, 960}, ecran.reduire(16000, 4000));
        assertArrayEquals(new int[]{960, 3840}, ecran.reduire(4000, 16000));
        assertArrayEquals(new int[]{3001, 700}, ecran.reduire(3001, 700));
        var libre = choix(Enregistrement.Format.JPEG, 95, Enregistrement.Compression.NORMALE, Enregistrement.Taille.LIBRE, 5001);
        int[] sphere = libre.reduire(16384, 8192);
        assertEquals(sphere[0], 2 * sphere[1], "une sphère complète reste au format 2:1");
    }

    @Test
    void lesLimitesRestentDansLImage() {
        try (Rect r = new Enregistrement.Limites(0.25, 0.1, 0.75, 1).dans(1000, 500)) {
            assertArrayEquals(new int[]{250, 50, 500, 450}, new int[]{r.x(), r.y(), r.width(), r.height()});
        }
        try (Rect r = new Enregistrement.Limites(0.999, 0.999, 1, 1).dans(20, 10)) {
            assertTrue(r.width() >= 1 && r.height() >= 1 && r.x() + r.width() <= 20 && r.y() + r.height() <= 10);
        }
    }

    /** L'image finale n'a pas tout à fait le cadrage de l'aperçu : la découpe doit suivre les objets. */
    @Test
    void lesLimitesSuiventLesObjets() {
        Mat scene = PanoramaStitcherTest.scene(1), agrandie = new Mat();
        Mat apercu = new Mat(scene, new Rect(100, 50, 1000, 500)).clone();
        resize(new Mat(scene, new Rect(80, 40, 1100, 540)), agrandie, new Size(2200, 1080), 0, 0, INTER_LINEAR);
        var r = Reperage.reporter(new Enregistrement.Limites(0.2, 0, 0.6, 0.5), apercu, agrandie);
        assertEquals(220 / 1100.0, r.gauche(), 0.002);
        assertEquals(0, r.haut(), "ce bord n'a pas été touché");
        assertEquals(620 / 1100.0, r.droite(), 0.002);
        assertEquals(260 / 540.0, r.bas(), 0.003);
        var autre = new Enregistrement.Limites(0.2, 0.1, 0.6, 0.5);
        assertEquals(autre, Reperage.reporter(autre, apercu, new Mat(500, 1000, CV_8UC3, Scalar.all(90))));
        assertEquals(autre, Reperage.reporter(autre, apercu, PanoramaStitcherTest.scene(2)));
    }

    /** Une visionneuse doit placer l'image découpée et réduite au même endroit de la sphère. */
    @Test
    void leChampVisuelSuitLaDecoupeEtLaReduction(@TempDir Path dossier) throws Exception {
        Champ champ = Champ.complet(4000, 2000).decouper(new Rect(1000, 500, 2000, 800)).reduire(500, 200);
        assertEquals(new Champ(1000, 250, 125, 500, 200), champ);
        assertEquals(Champ.complet(1000, 500), Champ.complet(4000, 2000).reduire(1000, 500));
        Path fichier = dossier.resolve("a.jpg");
        images.enregistrer(new Mat(200, 500, CV_8UC3), champ, Enregistrement.parDefaut(Enregistrement.Format.JPEG), fichier);
        assertEquals(champ, ImageService.lireChamp(fichier));
    }

    @Test
    void leTypeChoisiLEmporteSurLExtension() {
        assertEquals(Path.of("a.jpeg"), MainController.avecExtension(Path.of("a.jpeg"), Enregistrement.Format.JPEG));
        assertEquals(Path.of("a.tif"), MainController.avecExtension(Path.of("a.jpg"), Enregistrement.Format.TIFF));
        assertEquals(Path.of("rue v1.2.png"), MainController.avecExtension(Path.of("rue v1.2"), Enregistrement.Format.PNG));
        assertEquals(Path.of("vacances.jpg"), MainController.avecExtension(Path.of("vacances"), Enregistrement.Format.JPEG));
    }
}
