package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.DoubleIndexer;
import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.opencv.opencv_core.DMatchVector;
import org.bytedeco.opencv.opencv_core.DMatchVectorVector;
import org.bytedeco.opencv.opencv_core.KeyPointVector;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point2f;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_features2d.BFMatcher;
import org.bytedeco.opencv.opencv_features2d.SIFT;

import java.util.ArrayList;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_calib3d.RANSAC;
import static org.bytedeco.opencv.global.opencv_calib3d.estimateAffine2D;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_AREA;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

/**
 * Retrouve dans une image les limites choisies sur une autre version de la même image. Le Stitcher d'OpenCV refait son
 * calage en pleine taille : son panorama diffère de l'aperçu d'un ou deux centièmes, assez pour couper un objet.
 */
final class Reperage {

    private static final int COTE = 1600;
    private static final double ECART_MAX = 0.15;

    private Reperage() {
    }

    /** Renvoie les limites inchangées si les deux images ne peuvent pas être comparées. */
    static Enregistrement.Limites reporter(Enregistrement.Limites l, Mat apercu, Mat finale) {
        if (l.equals(Enregistrement.Limites.ENTIERES)) return l;
        try (PointerScope memoire = new PointerScope()) {
            Mat[] images = {reduire(apercu), reduire(finale)};
            KeyPointVector[] cles = {new KeyPointVector(), new KeyPointVector()};
            Mat[] descripteurs = {new Mat(), new Mat()};
            for (int i = 0; i < 2; i++)
                SIFT.create(4000, 3, 0.02, 10, 1.6, CV_8U).detectAndCompute(images[i], new Mat(), cles[i], descripteurs[i]);
            if (cles[0].size() < 12 || cles[1].size() < 12) return l;
            DMatchVectorVector voisins = new DMatchVectorVector();
            new BFMatcher(NORM_L2, false).knnMatch(descripteurs[0], descripteurs[1], voisins, 2);
            List<float[]> couples = new ArrayList<>();
            for (long k = 0; k < voisins.size(); k++) {
                DMatchVector v = voisins.get(k);
                if (v.size() < 2 || v.get(0).distance() > 0.7 * v.get(1).distance()) continue;
                Point2f a = cles[0].get(v.get(0).queryIdx()).pt(), b = cles[1].get(v.get(0).trainIdx()).pt();
                couples.add(new float[]{a.x(), a.y(), b.x(), b.y()});
            }
            if (couples.size() < 12) return l;
            Mat de = new Mat(couples.size(), 1, CV_32FC2), vers = new Mat(couples.size(), 1, CV_32FC2), retenus = new Mat();
            try (FloatIndexer d = de.createIndexer(); FloatIndexer v = vers.createIndexer()) {
                for (int k = 0; k < couples.size(); k++) {
                    float[] c = couples.get(k);
                    d.put(k, 0, c[0], c[1]);
                    v.put(k, 0, c[2], c[3]);
                }
            }
            Mat passage = estimateAffine2D(de, vers, retenus, RANSAC, 4, 5000, 0.995, 10);
            if (passage.empty() || countNonZero(retenus) < Math.max(12, couples.size() / 4)) return l;
            double[] p = new double[6];
            try (DoubleIndexer m = passage.createIndexer()) {
                for (int i = 0; i < 6; i++) p[i] = m.get(i / 3, i % 3);
            }
            // Un bord un peu penché dans l'image finale : son milieu est le meilleur compromis.
            double milieuX = (l.gauche() + l.droite()) / 2, milieuY = (l.haut() + l.bas()) / 2;
            Enregistrement.Limites r = new Enregistrement.Limites(
                    bord(p, 0, l.gauche(), milieuY, images), bord(p, 1, milieuX, l.haut(), images),
                    bord(p, 0, l.droite(), milieuY, images), bord(p, 1, milieuX, l.bas(), images));
            boolean plausible = Math.abs(r.gauche() - l.gauche()) < ECART_MAX && Math.abs(r.droite() - l.droite()) < ECART_MAX
                    && Math.abs(r.haut() - l.haut()) < ECART_MAX && Math.abs(r.bas() - l.bas()) < ECART_MAX;
            if (!plausible) return l;
            // Un bord laissé tel quel doit rester celui de l'image.
            return new Enregistrement.Limites(l.gauche() == 0 ? 0 : borner(r.gauche()), l.haut() == 0 ? 0 : borner(r.haut()),
                    l.droite() == 1 ? 1 : borner(r.droite()), l.bas() == 1 ? 1 : borner(r.bas()));
        }
    }

    private static double borner(double v) {
        return Math.clamp(v, 0, 1);
    }

    /** Coordonnée finale, de 0 à 1, du point (u, v) de l'aperçu, selon l'axe 0 (x) ou 1 (y). */
    private static double bord(double[] p, int axe, double u, double v, Mat[] images) {
        double valeur = p[3 * axe] * u * images[0].cols() + p[3 * axe + 1] * v * images[0].rows() + p[3 * axe + 2];
        return valeur / (axe == 0 ? images[1].cols() : images[1].rows());
    }

    private static Mat reduire(Mat image) {
        double echelle = Math.min(1, (double) COTE / Math.max(image.cols(), image.rows()));
        Mat petite = new Mat();
        resize(image, petite, new Size(Math.max(1, (int) Math.round(image.cols() * echelle)),
                Math.max(1, (int) Math.round(image.rows() * echelle))), 0, 0, INTER_AREA);
        return petite;
    }
}
