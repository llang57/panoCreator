package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.junit.jupiter.api.Assertions.*;

class CouleursTest {

    private static final Couleurs VIF = new Couleurs(0.3, 0.4, 0.5, 0.6);

    @Test
    void agitDansLeBonSens() {
        assertArrayEquals(new int[]{100, 100, 100}, pixel(Couleurs.NEUTRE, 100, 100, 100));
        for (int gris : new int[]{0, 255}) assertEquals(gris, pixel(new Couleurs(0.8, 0.7, 0, 0.9), gris, gris, gris)[1], "noir et blanc restent en place");
        assertTrue(pixel(new Couleurs(0.5, 0, 0, 0), 100, 100, 100)[1] > 115);
        assertTrue(pixel(new Couleurs(-0.5, 0, 0, 0), 100, 100, 100)[1] < 85);
        assertTrue(pixel(new Couleurs(0, 1, 0, 0), 60, 60, 60)[1] < 45 && pixel(new Couleurs(0, 1, 0, 0), 200, 200, 200)[1] > 215);
        assertTrue(pixel(new Couleurs(0, -1, 0, 0), 20, 20, 20)[1] > 60);
        int[] dore = pixel(new Couleurs(0, 0, 0.5, 0), 120, 120, 120);
        assertTrue(dore[2] > dore[1] && dore[1] > dore[0], "rouge renforcé, bleu réduit");
        assertEquals(120, 0.114 * dore[0] + 0.587 * dore[1] + 0.299 * dore[2], 1.5, "la clarté ne change pas");
        int[] gris = pixel(new Couleurs(0, 0, 0, -1), 30, 90, 200);
        assertTrue(gris[0] == gris[1] && gris[1] == gris[2]);
        int[] vif = pixel(new Couleurs(0, 0, 0, 0.5), 100, 120, 150);
        assertTrue(vif[2] > 155 && vif[0] < 95);
    }

    /** L'aperçu est retouché en pixels d'écran, le fichier en 8 ou 16 bits : le résultat doit être le même. */
    @Test
    void lApercuEtLeFichierSontPareils() {
        Mat scene = PanoramaStitcherTest.scene(3), profonde = new Mat(), retour = new Mat();
        int[] ecran = VIF.appliquer(ImageService.niveau(scene).pixels());
        scene.convertTo(profonde, CV_16U, 257, 0);
        try (Mat partie = new Mat(scene, new Rect(100, 50, 700, 400))) {       // une partie n'est pas continue en mémoire
            VIF.appliquer(partie);
        }
        VIF.appliquer(profonde);
        profonde.convertTo(retour, CV_8U, 1 / 257.0, 0);
        for (int y = 60; y < 440; y += 7)
            for (int x = 110; x < 790; x += 7) {
                int e = ecran[y * scene.cols() + x];
                for (int c = 0; c < 3; c++) {
                    int attendu = e >> 8 * c & 0xFF;
                    assertEquals(attendu, scene.ptr(y, x).get(c) & 0xFF, "8 bits");
                    assertEquals(attendu, retour.ptr(y, x).get(c) & 0xFF, 1, "16 bits");
                }
            }
        assertEquals(PanoramaStitcherTest.scene(3).ptr(10, 10).get(0), scene.ptr(10, 10).get(0), "le reste est intact");
    }

    private static int[] pixel(Couleurs c, int bleu, int vert, int rouge) {
        Mat m = new Mat(1, 1, CV_8UC3, new Scalar(bleu, vert, rouge, 0));
        c.appliquer(m);
        return new int[]{m.ptr(0).get(0) & 0xFF, m.ptr(0).get(1) & 0xFF, m.ptr(0).get(2) & 0xFF};
    }
}
