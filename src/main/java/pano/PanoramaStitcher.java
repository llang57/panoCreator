package pano;

import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_stitching.CameraParams;
import org.bytedeco.opencv.opencv_stitching.CameraParamsVector;
import org.bytedeco.opencv.opencv_stitching.Stitcher;

import java.nio.DoubleBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.CV_64F;
import static org.bytedeco.opencv.global.opencv_core.setUseOpenCL;
import static org.bytedeco.opencv.global.opencv_core.useOpenCL;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_AREA;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

/** Assemble des photos avec le Stitcher d'OpenCV (l'ordre des photos est indifférent). */
class PanoramaStitcher {

    static {
        BibliothequesNatives.sansFenetresOpenCv();
    }

    private static final int COTE_MASQUE = 1000;

    /**
     * @param utilisees indices des photos réellement présentes dans le panorama
     * @param champ     place de l'image dans la sphère complète, null si elle n'a pas pu être établie
     */
    record Resultat(Mat image, Set<Integer> utilisees, Champ champ) {
    }

    /** Assemble les photos, sans jamais utiliser la carte graphique. */
    Resultat assembler(List<Mat> photos, boolean recadrer) throws StitchException {
        if (photos.size() < 2) throw new StitchException(t("Il faut au moins deux photos."));

        Stitcher stitcher = Stitcher.create(Stitcher.PANORAMA);
        Mat pano = new Mat();
        int etat;
        // Jamais sur la carte graphique : si elle échoue ici, OpenCV lève une exception en libérant
        // sa mémoire et arrête tout le programme, sans que Java puisse l'intercepter.
        boolean carte = useOpenCL();
        setUseOpenCL(false);
        try {
            etat = stitcher.stitch(new MatVector(photos.toArray(Mat[]::new)), pano);
        } catch (RuntimeException e) {      // exception C++ levée par OpenCV
            StitchException erreur = new StitchException(
                    t("L'assemblage a échoué : ces photos sont peut-être trop différentes ou trop lourdes."));
            erreur.initCause(e);
            throw erreur;
        } finally {
            setUseOpenCL(carte);
        }
        if (etat != Stitcher.OK) throw new StitchException(expliquer(etat));

        Set<Integer> utilisees = new TreeSet<>();
        IntPointer indices = stitcher.component();
        for (long i = 0; i < indices.limit(); i++) utilisees.add(indices.get(i));

        Champ champ = champ(stitcher, photos, List.copyOf(utilisees), pano);
        if (recadrer) {
            // Copie, et non getMat() : une vue survivant au masque ferait planter OpenCV.
            Mat masque = new Mat();
            stitcher.resultMask().copyTo(masque);
            Bouchage.boucher(pano, masque, false);           // une fente ferait couper une grande partie de l'image
            Rect cadre = cadreUtile(masque);
            if (cadre.width() > 0 && cadre.height() > 0) {
                pano = new Mat(pano, cadre).clone();
                if (champ != null) champ = champ.decouper(cadre);
            }
        }
        return new Resultat(pano, utilisees, champ);
    }

    /**
     * Le Stitcher projette sur une sphère mais ne dit pas où se place son image : refait sa projection pour
     * le bord de chaque photo. Null si la taille obtenue ne correspond pas à l'image, donc si le calcul est faux.
     */
    private static Champ champ(Stitcher stitcher, List<Mat> photos, List<Integer> utilisees, Mat pano) {
        CameraParamsVector appareils = stitcher.cameras();
        int n = (int) appareils.size();
        if (n == 0 || n != utilisees.size()) return null;
        double agrandissement = 1 / stitcher.workScale();
        double[] focales = new double[n];
        for (int i = 0; i < n; i++) focales[i] = appareils.get(i).focal();
        Arrays.sort(focales);
        double rayon = agrandissement * (n % 2 == 1 ? focales[n / 2] : (focales[n / 2 - 1] + focales[n / 2]) / 2);

        double gauche = Double.MAX_VALUE, droite = -gauche, haut = gauche, bas = -gauche;
        for (int i = 0; i < n; i++) {
            CameraParams a = appareils.get(i);
            int l = photos.get(utilisees.get(i)).cols(), h = photos.get(utilisees.get(i)).rows();
            double f = a.focal() * agrandissement, cx = a.ppx() * agrandissement, cy = a.ppy() * agrandissement;
            double[] r = new double[9];
            try (Mat rotation = new Mat()) {
                a.R().convertTo(rotation, CV_64F);
                rotation.<DoubleBuffer>createBuffer().get(r);
            }
            for (int k = 0; k < 2 * (l + h); k++) {
                double x = k < 2 * l ? k / 2 : k % 2 * (l - 1), y = k < 2 * l ? k % 2 * (h - 1) : (k - 2 * l) / 2;
                double[] d = Rotation.appliquer(r, new double[]{(x - cx) / f, (y - cy) / (f * a.aspect()), 1});
                double u = rayon * Math.atan2(d[0], d[2]);
                double v = rayon * (Math.PI / 2 + Math.atan2(d[1], Math.hypot(d[0], d[2])));
                gauche = Math.min(gauche, u);
                droite = Math.max(droite, u);
                haut = Math.min(haut, v);
                bas = Math.max(bas, v);
            }
        }
        if (Math.abs(droite - gauche - pano.cols()) > 4 || Math.abs(bas - haut - pano.rows()) > 4) return null;
        int total = 2 * Math.max((int) Math.round(Math.PI * rayon), (pano.cols() + 1) / 2);
        return new Champ(total, Math.clamp(Math.round(gauche + total / 2.0), 0, total - pano.cols()),
                Math.max(0, (int) Math.round(haut)), pano.cols(), pano.rows());
    }

    private static String expliquer(int etat) {
        if (etat == Stitcher.ERR_NEED_MORE_IMGS)
            return t("Ces photos ne semblent pas se chevaucher. Vérifiez qu'elles montrent une zone commune.");
        return t("Impossible d'aligner ces photos. Essayez des photos prises du même endroit, au même zoom, avec "
                + "environ un tiers de zone commune.");
    }

    /** Grand rectangle sans bord noir. */
    static Rect cadreUtile(Mat masque) {
        return cadreUtile(masque, false, false);
    }

    /**
     * Plus grand rectangle sans bord noir, cherché sur un masque réduit pour rester rapide.
     *
     * @param centreH,centreV n'accepte que les rectangles centrés sur l'image, en largeur et en hauteur
     */
    static Rect cadreUtile(Mat masque, boolean centreH, boolean centreV) {
        int largeur = masque.cols(), hauteur = masque.rows();
        double echelle = Math.min(1.0, (double) COTE_MASQUE / Math.max(largeur, hauteur));
        int l = Math.max(1, (int) (largeur * echelle)), h = Math.max(1, (int) (hauteur * echelle));
        Mat petit = new Mat();
        resize(masque, petit, new Size(l, h), 0, 0, INTER_AREA);

        boolean[][] plein = new boolean[h][l];
        try (UByteIndexer pixels = petit.createIndexer()) {
            for (int y = 0; y < h; y++)
                for (int x = 0; x < l; x++) plein[y][x] = pixels.get(y, x) == 255;
        }
        // Ne garde que les points dont tout le trajet jusqu'à l'axe, et son reflet, sont pleins :
        // le plus grand rectangle est alors forcément symétrique.
        if (centreH)
            for (int y = 0; y < h; y++)
                for (int x = (l - 1) / 2; x >= 0; x--)
                    plein[y][x] = plein[y][l - 1 - x] = plein[y][x] && plein[y][l - 1 - x] && (x == (l - 1) / 2 || plein[y][x + 1]);
        if (centreV)
            for (int y = (h - 1) / 2; y >= 0; y--)
                for (int x = 0; x < l; x++)
                    plein[y][x] = plein[h - 1 - y][x] = plein[y][x] && plein[h - 1 - y][x] && (y == (h - 1) / 2 || plein[y + 1][x]);
        int[] r = plusGrandRectangle(plein);
        // Arrondi vers l'intérieur, pour ne pas réintroduire un liseré noir.
        int x1 = (int) Math.ceil(r[0] * (double) largeur / l), y1 = (int) Math.ceil(r[1] * (double) hauteur / h);
        int x2 = (int) ((r[0] + r[2]) * (double) largeur / l), y2 = (int) ((r[1] + r[3]) * (double) hauteur / h);
        return new Rect(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1));
    }

    /** Plus grand rectangle entièrement vrai, sous la forme {x, y, largeur, hauteur}. */
    static int[] plusGrandRectangle(boolean[][] plein) {
        int colonnes = plein[0].length;
        int[] hauteurs = new int[colonnes];
        int[] meilleur = new int[4];
        long aireMax = 0;
        for (int y = 0; y < plein.length; y++) {
            for (int x = 0; x < colonnes; x++) hauteurs[x] = plein[y][x] ? hauteurs[x] + 1 : 0;

            // Plus grand rectangle sous l'histogramme des hauteurs de la ligne y.
            Deque<Integer> pile = new ArrayDeque<>();
            for (int x = 0; x <= colonnes; x++) {
                int courante = x == colonnes ? 0 : hauteurs[x];
                while (!pile.isEmpty() && hauteurs[pile.peek()] >= courante) {
                    int h = hauteurs[pile.pop()];
                    int gauche = pile.isEmpty() ? 0 : pile.peek() + 1;
                    long aire = (long) h * (x - gauche);
                    if (aire > aireMax) {
                        aireMax = aire;
                        meilleur = new int[]{gauche, y - h + 1, x - gauche, h};
                    }
                }
                pile.push(x);
            }
        }
        return meilleur;
    }
}
