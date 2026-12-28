package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

class TamponTest {

    private static final int L = 2048, H = 1024;

    /** Mur rayé à l'horizontale, plus clair d'un côté que de l'autre. */
    private static Mat decor() {
        Mat m = new Mat(H, L, CV_8UC3);
        for (int x = 0; x < L; x += 8) {
            double clarte = 40 * Math.cos(2 * Math.PI * x / L);
            for (int y = 0; y < H; y += 32)
                rectangle(m, new Rect(x, y, 8, 32), (y / 32) % 2 == 0 ? new Scalar(90 + clarte, 110 + clarte, 130 + clarte, 0)
                        : new Scalar(150 + clarte, 150 + clarte, 120 + clarte, 0), -1, LINE_8, 0);
        }
        return m;
    }

    private static Mat avecTache(Mat decor) {
        Mat m = decor.clone();
        circle(m, new Point(700, 420), 22, new Scalar(0, 0, 255, 0), -1, LINE_8, 0);
        return m;
    }

    private static RenduSpherique.Resultat rendu(Mat image) {
        return new RenduSpherique.Resultat(image, new Mat(image.rows(), image.cols(), CV_8U, Scalar.all(255)), 1);
    }

    private static double[] direction(double x, double y) {
        double lon = (x / L - 0.5) * 2 * Math.PI, lat = (y / H - 0.5) * Math.PI;
        return new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)};
    }

    private static Tampon autour(double x, double y, double rayon) {
        List<double[]> tour = new ArrayList<>();
        for (int i = 0; i < 40; i++) tour.add(direction(x + rayon * Math.cos(i * Math.PI / 20), y + rayon * Math.sin(i * Math.PI / 20)));
        return Tampon.entourer(tour);
    }

    /** Plus grand écart avec le décor sans tache, légèrement flou : seul le dessin compte. */
    private static double ecart(Mat obtenue, Mat voulue) {
        Mat a = new Mat(), b = new Mat(), d = new Mat();
        blur(obtenue, a, new Size(5, 5));
        blur(voulue, b, new Size(5, 5));
        absdiff(a, b, d);
        double[] max = new double[1];
        minMaxLoc(d.reshape(1), new double[1], max, null, null, null);
        return max[0];
    }

    @Test
    void recouvreUneTacheEnSuivantLeDessin() {
        Mat decor = decor(), image = avecTache(decor);
        assertTrue(ecart(image, decor) > 100);
        Tampon pose = Tampon.poser(rendu(image), Cadrage.NEUTRE, List.of(autour(700, 420, 34))).getFirst();
        assertNotNull(pose.deplacement());
        assertTrue(ecart(image, decor) < 25, "écart " + ecart(image, decor));

        // En plus grand et en 16 bits, comme à l'enregistrement : la même image.
        Mat grande = new Mat(), profonde = new Mat(), retour = new Mat();
        resize(avecTache(decor), grande, new Size(2 * L, 2 * H), 0, 0, INTER_LINEAR);
        grande.convertTo(profonde, CV_16U, 257, 0);
        assertEquals(List.of(pose), Tampon.poser(rendu(profonde), Cadrage.NEUTRE, List.of(pose)));
        profonde.convertTo(retour, CV_8U, 1 / 257.0, 0);
        resize(retour, retour, new Size(L, H), 0, 0, INTER_AREA);
        assertTrue(ecart(retour, image) < 12, "écart " + ecart(retour, image));

        // Un autre essai prend ailleurs.
        Tampon autre = Tampon.poser(rendu(avecTache(decor)), Cadrage.NEUTRE, List.of(pose.ailleurs())).getFirst();
        assertNotEquals(pose, autre);
        assertTrue(Rotation.scalaire(Rotation.appliquer(pose.deplacement(), pose.centre()), Rotation.appliquer(autre.deplacement(), autre.centre())) < 0.99999);
    }

    @Test
    void copieLEndroitChoisi() {
        Mat image = decor();
        circle(image, new Point(1500, 500), 60, new Scalar(0, 255, 0, 0), -1, LINE_8, 0);
        Tampon t = autour(700, 500, 20).copier(direction(1500, 500));
        Tampon pose = Tampon.poser(rendu(image), Cadrage.NEUTRE, List.of(t)).getFirst();
        assertArrayEquals(direction(1500, 500), Rotation.appliquer(pose.deplacement(), pose.centre()), 1e-6);
        // Les couleurs s'accordent au pourtour : un vert uni devient un fond uni, sans rayure.
        var p = image.ptr(500, 700);
        assertTrue((p.get(1) & 0xFF) < 200, "le vert vif ne reste pas");
        assertArrayEquals(pose.centre(), autour(700, 500, 20).centre(), 1e-9);
    }

    /** Largeurs, en haut et en bas, puis hauteur d'un rectangle clair de 40 sur 24 copié avec cette forme. */
    private static int[] copie(Tampon.Forme forme, double[] rotation) {
        Mat image = new Mat(H, L, CV_8UC3, new Scalar(90, 90, 90, 0));
        rectangle(image, new Rect(1480, 500, 40, 24), new Scalar(200, 200, 200, 0), -1, LINE_8, 0);
        Tampon t = autour(700, 512, 70).copier(direction(1500, 512)).ajuster(forme, Cadrage.NEUTRE);
        if (rotation != null) t = t.apres(rotation).apres(Rotation.transposee(rotation));
        Tampon.poser(rendu(image), Cadrage.NEUTRE, List.of(t));
        int haut = H, bas = 0;
        var p = image.ptr(0, 0);
        for (int y = 430; y < 595; y++)
            if ((p.get(3L * (y * L + 700)) & 0xFF) > 145) {
                haut = Math.min(haut, y);
                bas = Math.max(bas, y);
            }
        int[] r = {0, 0, bas - haut + 1};
        for (int x = 620; x < 780; x++) {
            if ((p.get(3L * ((haut + 2) * L + x)) & 0xFF) > 145) r[0]++;
            if ((p.get(3L * ((bas - 2) * L + x)) & 0xFF) > 145) r[1]++;
        }
        return r;
    }

    @Test
    void deformeLeMorceauCopie() {
        proche(new int[]{40, 40, 24}, copie(Tampon.Forme.NEUTRE, null));
        proche(new int[]{60, 60, 24}, copie(new Tampon.Forme(1.5, 1, 0, 0), null));
        proche(new int[]{40, 40, 48}, copie(new Tampon.Forme(1, 2, 0, 0), null));
        proche(new int[]{24, 24, 40}, copie(new Tampon.Forme(1, 1, 90, 0), null));
        // Étiré avant d'être tourné : c'est la largeur du morceau qui change, pas celle de l'image.
        proche(new int[]{24, 24, 60}, copie(new Tampon.Forme(1.5, 1, 90, 0), Rotation.exponentielle(0.5, 1, -0.3)));
        int[] t = copie(new Tampon.Forme(1, 2, 0, 1), null);
        assertTrue(t[0] < 37 && t[1] > 43, "plus large en bas : " + java.util.Arrays.toString(t));
        t = copie(new Tampon.Forme(1, 2, 0, -1), null);
        assertTrue(t[0] > 43 && t[1] < 37, "plus large en haut : " + java.util.Arrays.toString(t));
    }

    private static void proche(int[] voulu, int[] obtenu) {
        for (int k = 0; k < 3; k++) assertEquals(voulu[k], obtenu[k], 2, java.util.Arrays.toString(obtenu));
    }

    /** Vers la droite, le curseur tourne dans le sens horaire. */
    @Test
    void tourneDansLeSensHoraire() {
        Mat image = new Mat(H, L, CV_8UC3, new Scalar(90, 90, 90, 0));
        rectangle(image, new Rect(1500, 508, 40, 8), new Scalar(200, 200, 200, 0), -1, LINE_8, 0);      // vers la droite du milieu
        Tampon.poser(rendu(image), Cadrage.NEUTRE, List.of(autour(700, 512, 70).copier(direction(1500, 512)).ajuster(new Tampon.Forme(1, 1, 90, 0), Cadrage.NEUTRE)));
        assertTrue((image.ptr(540, 700).get(0) & 0xFF) > 150 && (image.ptr(484, 700).get(0) & 0xFF) < 120, "vers le bas");
    }

    /** Ce qui est derrière l'appareil, ou à cheval sur les deux bords de l'image, se retouche comme le reste. */
    @Test
    void suitLOrientationEtLeBordDeLImage() {
        Mat decor = decor(), image = decor.clone();
        circle(image, new Point(0, 520), 20, new Scalar(0, 0, 255, 0), -1, LINE_8, 0);
        circle(image, new Point(L, 520), 20, new Scalar(0, 0, 255, 0), -1, LINE_8, 0);
        double[] demiTour = Rotation.exponentielle(0, Math.PI, 0);
        Tampon t = autour(0, 520, 32);
        Tampon pose = Tampon.poser(rendu(image), Cadrage.NEUTRE, List.of(t)).getFirst();
        assertTrue(ecart(image, decor) < 25, "écart " + ecart(image, decor));

        // Le même panorama tourné d'un demi-tour, retouche comprise.
        Tampon tourne = pose.apres(demiTour);
        assertEquals(pose, tourne);
        assertArrayEquals(Rotation.appliquer(demiTour, Rotation.appliquer(pose.deplacement(), pose.centre())),
                Rotation.appliquer(tourne.deplacement(), tourne.centre()), 1e-9);
    }

    @Test
    void refuseCeQuIlNePeutPasFaire() {
        assertNull(autour(700, 420, 400), "zone trop grande");
        Mat image = new Mat(H, L, CV_8UC3, Scalar.BLACK), masque = new Mat(H, L, CV_8U, Scalar.BLACK);
        Tampon t = Tampon.poser(new RenduSpherique.Resultat(image, masque, 0), Cadrage.NEUTRE, List.of(autour(700, 420, 20))).getFirst();
        assertNull(t.deplacement(), "rien à copier");
        assertNull(t.origine());
    }

    @Test
    void comblerUnTrouDansLImage() {
        Mat image = decor(), masque = new Mat(H, L, CV_8U, Scalar.all(255));
        for (Mat m : List.of(image, masque)) circle(m, new Point(900, 600), 30, Scalar.BLACK, -1, LINE_8, 0);
        Tampon.poser(new RenduSpherique.Resultat(image, masque, 1), Cadrage.NEUTRE, List.of(autour(900, 600, 40)));
        assertEquals(L * H, countNonZero(masque));
        assertTrue(ecart(image, decor()) < 40, "écart " + ecart(image, decor()));
    }
}
