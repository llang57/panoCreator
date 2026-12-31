package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Range;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Sol d'une photo sphérique, vu d'en haut comme une photo ordinaire, pour effacer un trépied dans un autre logiciel.
 *
 * @param fichier  image retouchée ; null si le sol a été extrait mais pas encore remis
 * @param rotation de cette vue vers le repère du calage de base
 * @param reduite  image retouchée en 8 bits, pour l'aperçu
 */
record Retouche(Path fichier, double[] rotation, Mat reduite) {

    static final int COTE_MAX = 4096, COTE_APERCU = 1600;
    /** Vue de 90° : la moitié de son côté vaut la focale. */
    private static final double BORD = 0.04;            // part du côté où la retouche se fond dans le panorama
    private static final int TRANCHE = 256;
    /** Appareil tourné vers le bas, l'avant du panorama en haut de l'image. */
    static final double[] VERS_LE_SOL = {1, 0, 0, 0, 0, 1, 0, -1, 0};

    /** Sol de l'image telle qu'elle est orientée. */
    static Retouche sous(Cadrage cadrage) {
        return new Retouche(null, Rotation.produit(Rotation.transposee(cadrage.rotation()), VERS_LE_SOL), null);
    }

    /** Vrai si une image retouchée est posée. */
    boolean posee() {
        return fichier != null;
    }

    /** Même endroit du sol, avec une image retouchée. */
    Retouche avec(Path autre, Mat image) {
        return new Retouche(autre, rotation, image);
    }

    /** Oublie l'image mais garde l'endroit, au cas où on la remettrait. */
    Retouche sansImage() {
        return new Retouche(null, rotation, null);
    }

    /** Même endroit après un nouveau calage dont le repère a tourné. */
    Retouche apres(double[] ancienVersNouveau) {
        return new Retouche(fichier, Rotation.produit(ancienVersNouveau, rotation), reduite);
    }

    /** Vrai si les deux posent la même image, ou n'en posent aucune. */
    static boolean memeImage(Retouche a, Retouche b) {
        return (a == null ? null : a.reduite) == (b == null ? null : b.reduite);
    }

    /** Côté de l'image à extraire pour ne rien perdre d'un panorama de cette largeur. */
    static int cote(int largeur) {
        return (int) Math.min(COTE_MAX, Math.round(largeur / Math.PI));
    }

    /** Extrait le sol d'un rendu équirectangulaire orienté selon {@code cadrage}. */
    Mat extraire(RenduSpherique.Resultat rendu, Cadrage cadrage, int cote) {
        return vue(rendu.image(), Rotation.produit(cadrage.rotation(), rotation), cote);
    }

    /** Vue carrée de 90° tirée d'une sphère équirectangulaire ; {@code r} mène de la vue à la sphère. */
    static Mat vue(Mat sphere, double[] r, int cote) {
        int l0 = sphere.cols(), h0 = sphere.rows();
        Mat sortie = new Mat(cote, cote, sphere.type());
        for (int debut = 0; debut < cote; debut += TRANCHE) {
            int premiere = debut, lignes = Math.min(TRANCHE, cote - debut);
            try (PointerScope memoire = new PointerScope()) {
                Mat mx = new Mat(lignes, cote, CV_32F), my = new Mat(lignes, cote, CV_32F);
                FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                IntStream.range(0, lignes).parallel().forEach(j -> {
                    float[] vx = new float[cote], vy = new float[cote];
                    double y = 2 * (premiere + j + 0.5) / cote - 1;
                    for (int i = 0; i < cote; i++) {
                        double[] d = Rotation.appliquer(r, new double[]{2 * (i + 0.5) / cote - 1, y, 1});
                        vx[i] = (float) ((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * l0 - 0.5);
                        // BORDER_WRAP, nécessaire au raccord ±180°, mêlerait le sol au ciel aux pôles.
                        vy[i] = (float) Math.clamp((Math.atan2(d[1], Math.hypot(d[0], d[2])) / Math.PI + 0.5) * h0 - 0.5, 1, h0 - 3);
                    }
                    bx.put(j * cote, vx);
                    by.put(j * cote, vy);
                });
                remap(sphere, sortie.rowRange(new Range(debut, debut + lignes)), mx, my, INTER_CUBIC, BORDER_WRAP, Scalar.BLACK);
            }
        }
        return sortie;
    }

    /** Repose l'image retouchée sur le rendu, modifié sur place ; renvoie le rendu avec sa nouvelle couverture. */
    RenduSpherique.Resultat poser(RenduSpherique.Resultat rendu, Cadrage cadrage, Mat retouchee) {
        double[] versVue = Rotation.transposee(Rotation.produit(cadrage.rotation(), rotation));
        Fenetre f = rendu.place();
        int l = rendu.image().cols(), h = rendu.image().rows(), cl = retouchee.cols(), ch = retouchee.rows();
        boolean profond = rendu.image().depth() == CV_16U;
        double[] couverts = new double[h];
        try (PointerScope memoire = new PointerScope()) {
            Mat image = retouchee;
            if (image.depth() != rendu.image().depth()) {
                image = new Mat();
                retouchee.convertTo(image, rendu.image().depth(), profond ? 257 : 1 / 257.0, 0);
            }
            Mat source = image;
            for (int debut = 0; debut < h; debut += TRANCHE) {
                int premiere = debut, lignes = Math.min(TRANCHE, h - debut);
                try (PointerScope parTranche = new PointerScope()) {
                    Mat mx = new Mat(lignes, l, CV_32F), my = new Mat(lignes, l, CV_32F), posee = new Mat();
                    FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                    float[] opacite = new float[lignes * l];
                    IntStream.range(0, lignes).parallel().forEach(j -> {
                        float[] vx = new float[l], vy = new float[l];
                        double lat = ((f.y() + premiere + j + 0.5) / f.hauteur() - 0.5) * Math.PI, cos = Math.cos(lat), sin = Math.sin(lat);
                        for (int i = 0; i < l; i++) {
                            double lon = ((f.x() + i + 0.5) / f.largeur() - 0.5) * 2 * Math.PI;
                            double[] d = Rotation.appliquer(versVue, new double[]{cos * Math.sin(lon), sin, cos * Math.cos(lon)});
                            if (d[2] <= 0) continue;
                            double x = d[0] / d[2], y = d[1] / d[2], bord = (1 - Math.max(Math.abs(x), Math.abs(y))) / 2;
                            if (bord <= 0) continue;
                            opacite[j * l + i] = (float) Math.min(1, bord / BORD);
                            vx[i] = (float) ((x + 1) / 2 * cl - 0.5);
                            vy[i] = (float) ((y + 1) / 2 * ch - 0.5);
                        }
                        bx.put(j * l, vx);
                        by.put(j * l, vy);
                    });
                    remap(source, posee, mx, my, INTER_LINEAR, BORDER_REPLICATE, Scalar.BLACK);
                    fondre(rendu, posee, opacite, premiere, lignes, l, profond, couverts);
                }
            }
        }
        double somme = 0, total = 0;
        for (int y = 0; y < h; y++) {
            double poids = Math.cos(((y + 0.5) / h - 0.5) * Math.PI);
            somme += poids * couverts[y];
            total += poids;
        }
        return new RenduSpherique.Resultat(rendu.image(), rendu.masque(), somme / total, rendu.bouches(), f);
    }

    private static void fondre(RenduSpherique.Resultat rendu, Mat posee, float[] opacite, int premiere, int lignes, int l,
                               boolean profond, double[] couverts) {
        ByteBuffer presence = rendu.masque().createBuffer();
        ByteBuffer dessous8 = profond ? null : rendu.image().createBuffer(), dessus8 = profond ? null : posee.createBuffer();
        ShortBuffer dessous16 = profond ? rendu.image().createBuffer() : null, dessus16 = profond ? posee.createBuffer() : null;
        IntStream.range(0, lignes).parallel().forEach(j -> {
            int compte = 0;
            for (int i = 0; i < l; i++) {
                int p = (premiere + j) * l + i;
                float a = opacite[j * l + i];
                if (a > 0) {
                    boolean vide = presence.get(p) == 0;            // rien dessous : ne pas fondre avec du noir
                    float k = vide ? 1 : a;
                    for (int c = 0; c < 3; c++) {
                        int s = 3 * p + c, t = 3 * (j * l + i) + c;
                        if (profond) dessous16.put(s, (short) Math.round((dessous16.get(s) & 0xFFFF) * (1 - k) + (dessus16.get(t) & 0xFFFF) * k));
                        else dessous8.put(s, (byte) Math.round((dessous8.get(s) & 0xFF) * (1 - k) + (dessus8.get(t) & 0xFF) * k));
                    }
                    presence.put(p, (byte) 255);
                }
                if (presence.get(p) != 0) compte++;
            }
            couverts[premiere + j] = (double) compte / l;
        });
    }
}
