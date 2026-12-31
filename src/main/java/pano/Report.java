package pano;

import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Évalue où se trouve, sur une photo, le détail désigné sur une autre. Les coordonnées partent du centre de la photo,
 * en fraction de son grand côté, comme dans {@link PointControle}.
 */
final class Report {

    /** Correspondance approchée entre deux photos ; null si le point n'est pas visible sur l'autre. */
    interface Passage {
        /** Position trouvée sur l'autre photo. */
        double[] de(double u, double v);
    }

    /**
     * @param versB,versA les deux sens
     * @param recherche   incertitude, en fraction du grand côté
     */
    record Lien(Passage versB, Passage versA, double recherche) {
    }

    /** @param reconnu vrai si le même détail a été retrouvé dans les pixels, et non seulement situé par le calcul */
    record Estimation(double u, double v, boolean reconnu) {
    }

    private static final int RAYON = 16;                 // demi-côté du carré comparé, en pixels de la photo réduite
    private static final double RESSEMBLANCE = 0.6;

    private Report() {
    }

    /** D'après l'orientation calculée des photos i et j, ou null si l'une n'est pas placée. */
    static Lien parCalage(AlignementSpherique.Resultat r, int i, int j, Mat photoI, Mat photoJ) {
        if (r.rotations()[i] == null || r.rotations()[j] == null) return null;
        return new Lien(passage(r, i, j, photoJ), passage(r, j, i, photoI), 0.01);
    }

    private static Passage passage(AlignementSpherique.Resultat r, int de, int vers, Mat arrivee) {
        int l = arrivee.cols(), h = arrivee.rows();
        double cote = Math.max(l, h);
        Projection projection = new Projection(r.objectif(vers), r.rotations()[vers], l, h);
        return (u, v) -> {
            double[] d = Rotation.appliquer(r.rotations()[de], r.objectif(de).rayon(u, v)), p = new double[3];
            return projection.projeter(d[0], d[1], d[2], p) ? new double[]{(p[0] - l / 2.0) / cote, (p[1] - h / 2.0) / cote} : null;
        };
    }

    /** D'après des points déjà posés {ua, va, ub, vb} : simple décalage avec un seul, rotation et échelle ensuite. */
    static Lien parPoints(List<double[]> couples) {
        if (couples.isEmpty()) return null;
        double[] m = new double[4];
        for (double[] c : couples) for (int k = 0; k < 4; k++) m[k] += c[k] / couples.size();
        double a = 0, b = 0, n = 0;
        for (double[] c : couples) {
            double x = c[0] - m[0], y = c[1] - m[1], x2 = c[2] - m[2], y2 = c[3] - m[3];
            a += x * x2 + y * y2;
            b += x * y2 - y * x2;
            n += x * x + y * y;
        }
        // Des points presque confondus ne disent rien de l'échelle ni de la rotation.
        boolean ecartes = n > 0.001 && Math.hypot(a, b) > 0.2 * n;
        double p = ecartes ? a / n : 1, q = ecartes ? b / n : 0, d = p * p + q * q;
        return new Lien((u, v) -> new double[]{m[2] + p * (u - m[0]) - q * (v - m[1]), m[3] + q * (u - m[0]) + p * (v - m[1])},
                (u, v) -> new double[]{m[0] + (p * (u - m[2]) + q * (v - m[3])) / d, m[1] + (p * (v - m[3]) - q * (u - m[2])) / d},
                ecartes ? 0.04 : 0.08);
    }

    /** Position sur B du détail (u, v) de A ; null s'il tombe hors de B. */
    static Estimation estimer(Lien lien, Mat a, Mat b, double u, double v) {
        double[] cible = lien.versB.de(u, v);
        if (cible == null) return null;
        double cote = Math.max(b.cols(), b.rows()), x = cible[0] * cote + b.cols() / 2.0, y = cible[1] * cote + b.rows() / 2.0;
        if (x < 0 || y < 0 || x >= b.cols() || y >= b.rows()) return null;
        double[] trouve = reconnaitre(lien, a, b, x, y);
        return trouve == null ? new Estimation(cible[0], cible[1], false)
                : new Estimation((trouve[0] - b.cols() / 2.0) / cote, (trouve[1] - b.rows() / 2.0) / cote, true);
    }

    /**
     * Redessine le voisinage du point tel que B devrait le montrer, puis le cherche autour de la position prévue.
     *
     * @return position en pixels sur B, ou null si rien ne ressemble assez
     */
    private static double[] reconnaitre(Lien lien, Mat a, Mat b, double x, double y) {
        try (PointerScope memoire = new PointerScope()) {
            int marge = RAYON + (int) Math.ceil(lien.recherche * Math.max(b.cols(), b.rows()));
            int cx = (int) x, cy = (int) y;
            int x1 = Math.max(0, cx - marge), y1 = Math.max(0, cy - marge);
            int x2 = Math.min(b.cols(), cx + marge + 1), y2 = Math.min(b.rows(), cy + marge + 1), n = 2 * RAYON + 1;
            if (x2 - x1 < n + 2 || y2 - y1 < n + 2) return null;

            Mat mx = new Mat(n, n, CV_32F), my = new Mat(n, n, CV_32F);
            FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
            double coteA = Math.max(a.cols(), a.rows()), coteB = Math.max(b.cols(), b.rows());
            for (int j = -RAYON; j <= RAYON; j++)
                for (int i = -RAYON; i <= RAYON; i++) {
                    double[] p = lien.versA.de((x + i - b.cols() / 2.0) / coteB, (y + j - b.rows() / 2.0) / coteB);
                    if (p == null) return null;                    // trop près du bord de A pour comparer
                    bx.put((float) (p[0] * coteA + a.cols() / 2.0 - 0.5));
                    by.put((float) (p[1] * coteA + a.rows() / 2.0 - 0.5));
                }
            Mat modele = new Mat(), grisModele = new Mat(), gris = new Mat(), notes = new Mat();
            remap(a, modele, mx, my, INTER_LINEAR);
            cvtColor(modele, grisModele, COLOR_BGR2GRAY);
            Mat moyenne = new Mat(), dispersion = new Mat();
            meanStdDev(grisModele, moyenne, dispersion);
            if (dispersion.<DoubleBuffer>createBuffer().get(0) < 3) return null;      // uni : tout s'y ressemble
            cvtColor(new Mat(b, new Rect(x1, y1, x2 - x1, y2 - y1)), gris, COLOR_BGR2GRAY);
            matchTemplate(gris, grisModele, notes, TM_CCOEFF_NORMED);
            DoublePointer max = new DoublePointer(1);
            Point ou = new Point();
            minMaxLoc(notes, null, max, null, ou, null);
            if (!(max.get() >= RESSEMBLANCE)) return null;
            double dx = 0, dy = 0;
            try (FloatIndexer note = notes.createIndexer()) {
                int c = ou.x(), l = ou.y();
                if (c > 0 && c < notes.cols() - 1) dx = sommet(note.get(l, c - 1), note.get(l, c), note.get(l, c + 1));
                if (l > 0 && l < notes.rows() - 1) dy = sommet(note.get(l - 1, c), note.get(l, c), note.get(l + 1, c));
            }
            // Le centre du modèle correspond à (x, y), et non au milieu d'un pixel.
            return new double[]{x1 + ou.x() + RAYON + 0.5 + dx, y1 + ou.y() + RAYON + 0.5 + dy};
        }
    }

    /** Position du maximum de la parabole passant par trois valeurs voisines. */
    private static double sommet(double avant, double centre, double apres) {
        double courbure = avant - 2 * centre + apres;
        return courbure >= 0 ? 0 : Math.clamp((avant - apres) / (2 * courbure), -0.5, 0.5);
    }
}
