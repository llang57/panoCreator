package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.javacpp.indexer.IntIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.bytedeco.opencv.global.opencv_photo.INPAINT_TELEA;
import static org.bytedeco.opencv.global.opencv_photo.inpaint;

/**
 * Bouche les fentes que les photos ont laissées entre elles, en prolongeant ce qui les entoure. Un trou plus large
 * reste noir : l'inventer tromperait.
 */
final class Bouchage {

    /** Recherche à taille fixe : l'aperçu et l'image enregistrée bouchent ainsi les mêmes trous. */
    private static final int LARGEUR = 2048;
    /** Demi-épaisseur maximale, en fraction de la largeur : un degré de part et d'autre dans une sphère. */
    private static final double EPAISSEUR = 1 / 360.0;
    private static final int BORD = 4;                  // le contour d'un trou est souvent éclairci par la fusion

    private Bouchage() {
    }

    /**
     * Modifie l'image et son masque ; renvoie le nombre de trous bouchés.
     *
     * @param tour vrai si le bord droit de l'image rejoint le gauche
     */
    static int boucher(Mat image, Mat masque, boolean tour) {
        int l = masque.cols(), h = masque.rows();
        if (countNonZero(masque) == (long) l * h) return 0;
        int lr = Math.min(LARGEUR, l), hr = Math.max(1, (int) Math.round((double) h * lr / l)), autour = tour ? lr / 8 : 0, bouches = 0;
        double k = (double) l / lr;
        try (PointerScope memoire = new PointerScope()) {
            Mat petit = new Mat(), vides = new Mat(), numeros = new Mat(), mesures = new Mat(), centres = new Mat(), profondeur = new Mat();
            resize(masque, petit, new Size(lr, hr), 0, 0, INTER_AREA);
            threshold(petit, vides, 254, 255, THRESH_BINARY_INV);
            copyMakeBorder(vides, vides, 0, 0, autour, autour, BORDER_WRAP, Scalar.BLACK);
            int n = connectedComponentsWithStats(vides, numeros, mesures, centres, 8, CV_32S);
            distanceTransform(vides, profondeur, DIST_L2, DIST_MASK_5);
            double[] demi = new double[n];
            try (IntIndexer numero = numeros.createIndexer(); FloatIndexer p = profondeur.createIndexer()) {
                for (int y = 0; y < vides.rows(); y++)
                    for (int x = 0; x < vides.cols(); x++) {
                        int c = numero.get(y, x);
                        if (c > 0) demi[c] = Math.max(demi[c], p.get(y, x));
                    }
            }
            try (IntIndexer m = mesures.createIndexer()) {
                for (int c = 1; c < n; c++) {
                    if (demi[c] > EPAISSEUR * lr) continue;
                    int x = m.get(c, CC_STAT_LEFT), y = m.get(c, CC_STAT_TOP), cl = m.get(c, CC_STAT_WIDTH), ch = m.get(c, CC_STAT_HEIGHT);
                    // Au raccord, le même trou apparaît deux fois dans l'image prolongée.
                    if (tour && cl < lr && (x < autour && x + cl <= autour || x >= autour + lr || x == 0)) continue;
                    try (PointerScope parTrou = new PointerScope()) {
                        Mat trou = new Mat();
                        compare(new Mat(numeros, new Rect(x, y, cl, ch)), new Mat(new Size(1, 1), CV_32S, Scalar.all(c)), trou, CMP_EQ);
                        if (boucher(image, masque, trou, (int) ((x - autour) * k), (int) (y * k), (int) Math.ceil(cl * k), (int) Math.ceil(ch * k), k, tour))
                            bouches++;
                    }
                }
            }
        }
        return bouches;
    }

    /** Renvoie faux si ce trou l'était déjà : celui qui passe d'un bord à l'autre se présente deux fois. */
    private static boolean boucher(Mat image, Mat masque, Mat trou, int x, int y, int cl, int ch, double k, boolean tour) {
        int l = masque.cols(), h = masque.rows(), marge = BORD + 16 + (int) Math.ceil(k);
        int y1 = Math.max(0, y - marge), y2 = Math.min(h, y + ch + marge), x1 = x - marge, x2 = x + cl + marge;
        if (!tour) {
            x1 = Math.max(0, x1);
            x2 = Math.min(l, x2);
        } else if (x2 - x1 > l) {
            x1 = 0;
            x2 = l;
        }
        Mat place = Mat.zeros(y2 - y1, x2 - x1, CV_8U).asMat(), agrandi = new Mat();
        resize(trou, agrandi, new Size(cl, ch), 0, 0, INTER_NEAREST);
        Rect commun = new Rect(Math.max(0, x - x1), y - y1, 0, 0);
        int decale = Math.max(0, x1 - x);
        commun.width(Math.min(cl - decale, place.cols() - commun.x()));
        commun.height(Math.min(ch, place.rows() - commun.y()));
        new Mat(agrandi, new Rect(decale, 0, commun.width(), commun.height())).copyTo(new Mat(place, commun));
        dilate(place, place, carre((int) Math.ceil(k) + 1));
        Mat dessus = bande(masque, x1, y1, x2 - x1, y2 - y1), absent = new Mat(), zone = new Mat();
        compare(dessus, new Mat(new Size(1, 1), CV_8U, Scalar.all(0)), absent, CMP_EQ);
        bitwise_and(absent, place, absent);
        if (countNonZero(absent) == 0) return false;
        dilate(absent, zone, carre(BORD));
        Mat morceau = bande(image, x1, y1, x2 - x1, y2 - y1), bouche = new Mat();
        if (morceau.depth() == CV_8U) inpaint(morceau, zone, bouche, 5, INPAINT_TELEA);
        else {                                          // en 16 bits, OpenCV n'accepte qu'un canal à la fois
            MatVector canaux = new MatVector(), faits = new MatVector(3);
            split(morceau, canaux);
            for (int c = 0; c < 3; c++) {
                Mat fait = new Mat();
                inpaint(canaux.get(c), zone, fait, 5, INPAINT_TELEA);
                faits.put(c, fait);
            }
            merge(faits, bouche);
        }
        reposer(bouche, zone, image, x1, y1);
        reposer(new Mat(zone.size(), CV_8U, Scalar.all(255)), absent, masque, x1, y1);
        return true;
    }

    private static Mat carre(int rayon) {
        return getStructuringElement(MORPH_RECT, new Size(2 * rayon + 1, 2 * rayon + 1), new Point(-1, -1));
    }

    /** Copie d'un rectangle qui peut dépasser à gauche ou à droite, l'image étant alors supposée faire le tour. */
    private static Mat bande(Mat source, int x, int y, int l, int h) {
        Mat copie = new Mat(h, l, source.type());
        for (int fait = 0; fait < l; ) {
            int depart = Math.floorMod(x + fait, source.cols()), large = Math.min(l - fait, source.cols() - depart);
            new Mat(source, new Rect(depart, y, large, h)).copyTo(new Mat(copie, new Rect(fait, 0, large, h)));
            fait += large;
        }
        return copie;
    }

    private static void reposer(Mat morceau, Mat zone, Mat vers, int x, int y) {
        for (int fait = 0; fait < morceau.cols(); ) {
            int arrivee = Math.floorMod(x + fait, vers.cols()), large = Math.min(morceau.cols() - fait, vers.cols() - arrivee);
            Rect r = new Rect(fait, 0, large, morceau.rows());
            new Mat(morceau, r).copyTo(new Mat(vers, new Rect(arrivee, y, large, morceau.rows())), new Mat(zone, r));
            fait += large;
        }
    }
}
