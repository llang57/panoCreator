package pano;

import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_stitching.Stitcher;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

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

    /** @param utilisees indices des photos réellement présentes dans le panorama */
    record Resultat(Mat image, Set<Integer> utilisees) {
    }

    Resultat assembler(List<Mat> photos, boolean recadrer) throws StitchException {
        if (photos.size() < 2) throw new StitchException("Il faut au moins deux photos.");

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
                    "L'assemblage a échoué : ces photos sont peut-être trop différentes ou trop lourdes.");
            erreur.initCause(e);
            throw erreur;
        } finally {
            setUseOpenCL(carte);
        }
        if (etat != Stitcher.OK) throw new StitchException(expliquer(etat));

        Set<Integer> utilisees = new TreeSet<>();
        IntPointer indices = stitcher.component();
        for (long i = 0; i < indices.limit(); i++) utilisees.add(indices.get(i));

        if (recadrer) {
            // Copie, et non getMat() : une vue survivant au masque ferait planter OpenCV.
            Mat masque = new Mat();
            stitcher.resultMask().copyTo(masque);
            Rect cadre = cadreUtile(masque);
            if (cadre.width() > 0 && cadre.height() > 0) pano = new Mat(pano, cadre).clone();
        }
        return new Resultat(pano, utilisees);
    }

    private static String expliquer(int etat) {
        if (etat == Stitcher.ERR_NEED_MORE_IMGS)
            return "Ces photos ne semblent pas se chevaucher. Vérifiez qu'elles montrent une zone commune.";
        return "Impossible d'aligner ces photos. Essayez des photos prises du même endroit, "
                + "au même zoom, avec environ un tiers de zone commune.";
    }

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
