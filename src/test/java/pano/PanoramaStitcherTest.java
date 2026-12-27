package pano;

import org.bytedeco.opencv.opencv_core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.bytedeco.opencv.global.opencv_core.CV_8UC3;
import static org.bytedeco.opencv.global.opencv_core.useOpenCL;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

class PanoramaStitcherTest {

    private final PanoramaStitcher assembleur = new PanoramaStitcher();

    /** Paysage artificiel : formes aléatoires, donc riche en points d'intérêt. */
    static Mat scene(long graine) {
        Random r = new Random(graine);
        Mat m = new Mat(600, 1400, CV_8UC3, new Scalar(200, 180, 160, 0));
        for (int i = 0; i < 1500; i++) {
            Point p = new Point(r.nextInt(1400), r.nextInt(600));
            Scalar couleur = new Scalar(r.nextInt(256), r.nextInt(256), r.nextInt(256), 0);
            if (i % 2 == 0) circle(m, p, 3 + r.nextInt(18), couleur, -1, LINE_AA, 0);
            else rectangle(m, p, new Point(p.x() + 5 + r.nextInt(35), p.y() + 5 + r.nextInt(35)), couleur, -1, LINE_AA, 0);
        }
        return m;
    }

    private static Mat extrait(Mat scene, int x) {
        return new Mat(scene, new Rect(x, 0, 800, 600)).clone();
    }

    @Test
    void assembleDeuxPhotosQuiSeChevauchent() throws Exception {
        Mat scene = scene(1);
        var r = assembleur.assembler(List.of(extrait(scene, 0), extrait(scene, 400)), true);
        assertEquals(Set.of(0, 1), r.utilisees());
        assertTrue(r.image().cols() > 1000, "largeur " + r.image().cols());
    }

    /** Une erreur de la carte graphique dans le Stitcher arrête tout le programme : il doit s'en passer. */
    @Test
    void nUtilisePasLaCarteGraphique() throws Exception {
        Mat scene = scene(1);
        List<Mat> photos = List.of(extrait(scene, 0), extrait(scene, 400));
        List<Boolean> pendant = new ArrayList<>();
        List<Mat> espion = new AbstractList<>() {       // consultée au moment de l'assemblage
            @Override
            public Mat get(int i) {
                pendant.add(useOpenCL());
                return photos.get(i);
            }

            @Override
            public int size() {
                return photos.size();
            }
        };
        CarteGraphique.activer(true);
        try {
            boolean avant = useOpenCL();                // faux sur une machine sans carte
            assembleur.assembler(espion, true);
            assertEquals(List.of(false, false), pendant.subList(0, 2));     // ensuite, seules les tailles sont lues
            assertEquals(avant, useOpenCL());
        } finally {
            CarteGraphique.activer(false);
        }
    }

    @Test
    void signaleLaPhotoSansRapport() throws Exception {
        Mat scene = scene(1);
        var r = assembleur.assembler(List.of(extrait(scene, 0), extrait(scene(2), 0), extrait(scene, 400)), false);
        assertEquals(Set.of(0, 2), r.utilisees());
    }

    @Test
    void refuseDesPhotosSansZoneCommune() {
        assertThrows(StitchException.class,
                () -> assembleur.assembler(List.of(extrait(scene(1), 0), extrait(scene(2), 0)), true));
    }

    @Test
    void trouveLePlusGrandRectangle() {
        boolean[][] masque = {
                {false, true, true, false},
                {true, true, true, true},
                {true, true, true, true},
                {false, false, true, false}};
        assertArrayEquals(new int[]{0, 1, 4, 2}, PanoramaStitcher.plusGrandRectangle(masque));
        assertArrayEquals(new int[4], PanoramaStitcher.plusGrandRectangle(new boolean[3][3]));
    }

    @Test
    void relitUnFichierAuNomAccentue(@TempDir Path dossier) throws IOException {
        ImageService images = new ImageService();
        for (String nom : List.of("été à Noël.jpg", "été à Noël.png")) {
            images.enregistrer(scene(3), dossier.resolve(nom));
            Mat relue = images.charger(dossier.resolve(nom));
            assertEquals(1400, relue.cols());
            assertEquals(600, relue.rows());
        }
    }

    @Test
    void refuseUnFichierQuiNestPasUneImage(@TempDir Path dossier) throws IOException {
        Path faux = Files.writeString(dossier.resolve("faux.jpg"), "pas une image");
        assertThrows(IOException.class, () -> new ImageService().charger(faux));
    }
}
