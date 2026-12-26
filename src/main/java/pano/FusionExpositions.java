package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.MatVector;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_photo.MergeMertens;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.bytedeco.opencv.global.opencv_photo.createMergeMertens;

/**
 * Réunit les photos d'une même vue prises avec des expositions différentes (« bracketing ») :
 * le détail des zones claires vient des photos sombres, celui des ombres des photos claires.
 */
final class FusionExpositions {

    /** Écart de luminosité à partir duquel deux photos sont des expositions différentes. */
    private static final double RAPPORT_MIN = 1.2;

    private static final int COTE = 48;

    /**
     * Photos d'une même vue.
     *
     * @param reference photo d'exposition médiane, sur laquelle les autres sont recalées
     * @param autres    indices des autres photos
     * @param rotations orientation des autres photos dans le repère de la référence
     */
    record Pile(int reference, Objectif objectif, int[] autres, double[][] rotations) {
    }

    private FusionExpositions() {
    }

    /**
     * Repère sur des vignettes les photos qui semblent être d'autres expositions d'une même vue.
     * Renvoie des couples {photo d'exposition médiane, autre photo}, à confirmer point par point.
     */
    static List<int[]> pressentir(List<Mat> photos, int[] groupes) {
        int n = photos.size();
        double[] clartes = photos.stream().mapToDouble(FusionExpositions::clarte).toArray();
        double[][] vignettes = photos.stream().map(FusionExpositions::vignette).toArray(double[][]::new);
        boolean[] classee = new boolean[n];
        List<int[]> couples = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (classee[i]) continue;
            // De proche en proche : la plus sombre et la plus claire n'ont parfois rien de lisible en commun.
            List<Integer> vue = new ArrayList<>(List.of(i));
            for (int k = 0; k < vue.size(); k++) {
                int p = vue.get(k);
                for (int j = 0; j < n; j++)
                    if (!classee[j] && !vue.contains(j) && groupes[j] == groupes[p]
                            && photos.get(j).cols() == photos.get(p).cols() && photos.get(j).rows() == photos.get(p).rows()
                            && ressemblance(vignettes[p], vignettes[j]) > 0.9) vue.add(j);
            }
            vue.sort(Comparator.comparingDouble(j -> clartes[j]));
            if (vue.size() < 2 || clartes[vue.getLast()] < RAPPORT_MIN * clartes[vue.getFirst()]) continue;
            int reference = vue.get(vue.size() / 2);
            for (int j : vue) {
                classee[j] = true;
                if (j != reference) couples.add(new int[]{reference, j});
            }
        }
        return couples;
    }

    /** Logarithme de la luminosité, assez flou pour tolérer un léger mouvement ; NaN où l'image est bouchée ou brûlée. */
    private static double[] vignette(Mat photo) {
        try (Mat gris = new Mat(); Mat petite = new Mat(); Size taille = new Size(COTE, COTE); Size flou = new Size(5, 5)) {
            cvtColor(photo, gris, COLOR_BGR2GRAY);
            resize(gris, petite, taille, 0, 0, INTER_AREA);
            GaussianBlur(petite, petite, flou, 0);
            double[] v = new double[COTE * COTE];
            try (UByteIndexer p = petite.createIndexer()) {
                for (int k = 0; k < v.length; k++) {
                    int valeur = p.get(k / COTE, k % COTE);
                    v[k] = valeur > 12 && valeur < 243 ? Math.log(valeur) : Double.NaN;
                }
            }
            return v;
        }
    }

    /** Corrélation là où les deux photos sont correctement exposées ; elle ne dépend pas de l'exposition. */
    private static double ressemblance(double[] a, double[] b) {
        double n = 0, sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
        for (int k = 0; k < a.length; k++) {
            if (Double.isNaN(a[k]) || Double.isNaN(b[k])) continue;
            n++;
            sa += a[k];
            sb += b[k];
            saa += a[k] * a[k];
            sbb += b[k] * b[k];
            sab += a[k] * b[k];
        }
        if (n < 0.1 * a.length) return 0;
        double va = saa - sa * sa / n, vb = sbb - sb * sb / n;
        return va < 1e-9 || vb < 1e-9 ? 0 : (sab - sa * sb / n) / Math.sqrt(va * vb);
    }

    static List<Pile> detecter(List<Mat> photos, AlignementSpherique.Resultat alignement) {
        List<Integer> restantes = new ArrayList<>(alignement.utilisees());
        List<Pile> piles = new ArrayList<>();
        double[] clartes = new double[photos.size()];
        for (int i : restantes) clartes[i] = clarte(photos.get(i));
        while (!restantes.isEmpty()) {
            int premiere = restantes.getFirst();
            List<Integer> vue = new ArrayList<>(restantes.stream()
                    .filter(i -> memeVue(photos, alignement, premiere, i)).toList());
            restantes.removeAll(vue);
            vue.sort(Comparator.comparingDouble(i -> clartes[i]));
            if (vue.size() < 2 || clartes[vue.getLast()] < RAPPORT_MIN * clartes[vue.getFirst()]) continue;
            int reference = vue.get(vue.size() / 2);
            double[] inverse = Rotation.transposee(alignement.rotations()[reference]);
            int[] autres = vue.stream().filter(i -> i != reference).mapToInt(i -> i).toArray();
            piles.add(new Pile(reference, alignement.objectif(reference), autres, IntStream.of(autres)
                    .mapToObj(i -> Rotation.produit(inverse, alignement.rotations()[i])).toArray(double[][]::new)));
        }
        return piles;
    }

    private static boolean memeVue(List<Mat> photos, AlignementSpherique.Resultat alignement, int i, int j) {
        if (i == j) return true;
        Mat a = photos.get(i), b = photos.get(j);
        if (alignement.groupes()[i] != alignement.groupes()[j] || a.cols() != b.cols() || a.rows() != b.rows()) return false;
        double[] r = Rotation.produit(Rotation.transposee(alignement.rotations()[i]), alignement.rotations()[j]);
        double angle = Math.toDegrees(Math.acos(Math.clamp((r[0] + r[4] + r[8] - 1) / 2, -1, 1)));
        return angle < Math.max(1.5, 0.04 * alignement.objectif(i).angleDeVue());
    }

    private static double clarte(Mat photo) {
        try (Scalar m = mean(photo)) {
            return Math.max(1, (m.get(0) + m.get(1) + m.get(2)) / 3);
        }
    }

    /** Photo fusionnée, au cadrage de la référence et aux dimensions demandées. */
    static Mat fusionner(RenduSpherique.Source source, Pile pile, int largeur, int hauteur) throws IOException {
        Mat resultat = new Mat();
        try (PointerScope memoire = new PointerScope()) {
            Mat reference = reduire(source.photo(pile.reference), largeur, hauteur);
            List<Mat> vues = new ArrayList<>(List.of(reference));
            for (int k = 0; k < pile.autres.length; k++)
                vues.add(recaler(reduire(source.photo(pile.autres[k]), largeur, hauteur), reference, pile.objectif, pile.rotations[k]));
            Mat fusion = new Mat();
            try (MergeMertens melange = createMergeMertens()) {
                melange.process(new MatVector(vues.toArray(Mat[]::new)), fusion);
            }
            fusion.convertTo(resultat, CV_8U, 255, 0);
        }
        return resultat;
    }

    private static Mat reduire(Mat photo, int largeur, int hauteur) {
        if (photo.cols() == largeur && photo.rows() == hauteur) return photo;
        Mat petite = new Mat();
        resize(photo, petite, new Size(largeur, hauteur), 0, 0, INTER_AREA);
        photo.close();                            // photo relue du disque : inutile de la garder
        return petite;
    }

    /** Superpose une photo à la référence ; ce qu'elle ne montre pas est repris de la référence. */
    private static Mat recaler(Mat photo, Mat reference, Objectif objectif, double[] rotation) {
        int l = reference.cols(), h = reference.rows();
        double cote = Math.max(l, h);
        Mat mx = new Mat(h, l, CV_32F), my = new Mat(h, l, CV_32F), dehors = new Mat(h, l, CV_8U), recalee = new Mat();
        Projection projection = new Projection(objectif, rotation, photo.cols(), photo.rows());
        try (FloatIndexer x = mx.createIndexer(); FloatIndexer y = my.createIndexer(); UByteIndexer d = dehors.createIndexer()) {
            IntStream.range(0, h).parallel().forEach(j -> {
                double[] point = new double[3];
                for (int i = 0; i < l; i++) {
                    double[] r = objectif.rayon((i + 0.5 - l / 2.0) / cote, (j + 0.5 - h / 2.0) / cote);
                    boolean visible = projection.projeter(r[0], r[1], r[2], point);
                    x.put(j, i, visible ? (float) (point[0] - 0.5) : 0);
                    y.put(j, i, visible ? (float) (point[1] - 0.5) : 0);
                    d.put(j, i, visible ? 0 : 255);
                }
            });
        }
        remap(photo, recalee, mx, my, INTER_CUBIC, BORDER_REPLICATE, Scalar.BLACK);
        reference.copyTo(recalee, dehors);
        return recalee;
    }
}
