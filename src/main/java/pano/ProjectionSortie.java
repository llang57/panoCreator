package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Range;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.nio.FloatBuffer;
import java.util.List;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Façon de mettre la sphère à plat dans l'image enregistrée. Le rendu est toujours fait en équirectangulaire,
 * puis converti : coutures et fusion ne dépendent pas de la projection.
 * Les coordonnées planes ont pour unité la focale et pour origine le centre de l'image, y vers le bas.
 */
enum ProjectionSortie {

    SPHERIQUE("Sphérique", "Convient à tous les panoramas."),
    CYLINDRIQUE("Cylindrique", "Garde leur hauteur aux bâtiments. Jusqu'à un tour complet, si la vue n'est pas trop haute.",
            Math.PI, Math.tan(Math.toRadians(60)), 1),
    PANINI("Panini", "Aspect naturel pour une rue, une place ou une pièce, jusqu'à 220° de large.",
            2 * Math.tan(Math.toRadians(55)), Math.tan(Math.toRadians(60)), 1),
    PLANE("Plane", "Toutes les lignes droites restent droites. Pour une vue de moins de 100° : au-delà, les bords s'étirent.",
            Math.tan(Math.toRadians(65)), Math.tan(Math.toRadians(65)), 1),

    EQUIRECTANGULAIRE("Image 360°", "La seule que les visionneuses 360° reconnaissent."),
    PLANETE("Petite planète", "Le sol forme une boule au milieu de l'image, le ciel l'entoure.",
            2 * Math.tan(Math.toRadians(67.5)), 2 * Math.tan(Math.toRadians(67.5)), 0.5),
    TUNNEL("Planète inversée", "Le ciel est au milieu de l'image, le sol l'entoure.",
            2 * Math.tan(Math.toRadians(67.5)), 2 * Math.tan(Math.toRadians(67.5)), 0.5);

    static final List<ProjectionSortie> POUR_PANORAMA = List.of(SPHERIQUE, CYLINDRIQUE, PANINI, PLANE);
    static final List<ProjectionSortie> POUR_SPHERE = List.of(EQUIRECTANGULAIRE, PLANETE, TUNNEL);

    private static final int COTE_MAX = 16384;
    private static final int TRANCHE = 256;

    final String description;
    private final String libelle;
    private final double demiLargeur, demiHauteur, finesse;

    ProjectionSortie(String libelle, String description) {
        this(libelle, description, 0, 0, 1);
    }

    /**
     * @param demiLargeur,demiHauteur étendue maximale : plus loin, l'image s'étirerait à l'infini
     * @param finesse définition au centre par rapport au rendu ; réduite là où la projection agrandit l'essentiel
     */
    ProjectionSortie(String libelle, String description, double demiLargeur, double demiHauteur, double finesse) {
        this.libelle = libelle;
        this.description = description;
        this.demiLargeur = demiLargeur;
        this.demiHauteur = demiHauteur;
        this.finesse = finesse;
    }

    @Override
    public String toString() {
        return libelle;
    }

    /** Vrai si le rendu équirectangulaire est gardé tel quel. */
    boolean directe() {
        return demiLargeur == 0;
    }

    /** Image centrée sur le sol ou le ciel, et non sur l'horizon. */
    boolean planete() {
        return this == PLANETE || this == TUNNEL;
    }

    /** Longitude et latitude, en radians, y en bas, du point (x, y) de l'image. */
    void versSphere(double x, double y, double[] sortie) {
        switch (this) {
            case CYLINDRIQUE -> {
                sortie[0] = x;
                sortie[1] = Math.atan(y);
            }
            case PANINI -> {
                sortie[0] = 2 * Math.atan(x / 2);
                sortie[1] = Math.atan(y / (1 + x * x / 4));
            }
            case PLANE -> {
                sortie[0] = Math.atan(x);
                sortie[1] = Math.atan(y / Math.sqrt(1 + x * x));
            }
            case PLANETE -> {                       // vu d'en haut, le centre du panorama vers le haut de l'image
                sortie[0] = Math.atan2(x, -y);
                sortie[1] = Math.PI / 2 - 2 * Math.atan(Math.hypot(x, y) / 2);
            }
            case TUNNEL -> {                        // vu d'en bas, le centre du panorama vers le bas de l'image
                sortie[0] = Math.atan2(x, y);
                sortie[1] = 2 * Math.atan(Math.hypot(x, y) / 2) - Math.PI / 2;
            }
            default -> {
                sortie[0] = x;
                sortie[1] = y;
            }
        }
    }

    /** Vrai si l'image montre cette direction, dans les limites de la projection. */
    boolean montre(double lon, double lat) {
        double x, y;
        switch (this) {
            case CYLINDRIQUE -> {
                x = lon;
                y = Math.tan(lat);
            }
            case PANINI -> {
                x = 2 * Math.tan(lon / 2);
                y = Math.tan(lat) * (1 + x * x / 4);
            }
            case PLANE -> {
                if (Math.cos(lon) <= 0) return false;
                x = Math.tan(lon);
                y = Math.tan(lat) / Math.cos(lon);
            }
            default -> {
                return true;
            }
        }
        return Math.abs(x) <= demiLargeur && Math.abs(y) <= demiHauteur;
    }

    /** Position dans le rendu équirectangulaire, de 0 à 1, du point (u, v) de l'image entière, de 0 à 1. */
    double[] versRendu(double u, double v) {
        if (directe()) return new double[]{u, v};
        double[] d = new double[2];
        versSphere((2 * u - 1) * demiLargeur, (2 * v - 1) * demiHauteur, d);
        return new double[]{d[0] / (2 * Math.PI) + 0.5, d[1] / Math.PI + 0.5};
    }

    /** Part de la surface photographiée que cette projection laisse hors de l'image, entre 0 et 1. */
    double perte(Mat masque) {
        if (directe() || planete()) return 0;
        double total = 0, perdue = 0;
        int pas = Math.max(1, masque.cols() / 512);
        try (UByteIndexer m = masque.createIndexer()) {
            for (int j = pas / 2; j < masque.rows(); j += pas) {
                double lat = ((j + 0.5) / masque.rows() - 0.5) * Math.PI, poids = Math.cos(lat);
                for (int i = pas / 2; i < masque.cols(); i += pas) {
                    if (m.get(j, i) == 0) continue;
                    total += poids;
                    if (!montre(((i + 0.5) / masque.cols() - 0.5) * 2 * Math.PI, lat)) perdue += poids;
                }
            }
        }
        return total == 0 ? 0 : perdue / total;
    }

    /** Convertit le rendu, qui est alors libéré ; le renvoie tel quel si la projection est directe. */
    RenduSpherique.Resultat appliquer(RenduSpherique.Resultat rendu) {
        if (directe()) return rendu;
        Mat image = new Mat(), masque = new Mat();            // survivent à la portée ci-dessous
        try (rendu; PointerScope memoire = new PointerScope()) {
            int l0 = rendu.image().cols(), h0 = rendu.image().rows();
            double focale = Math.min(finesse * l0 / (2 * Math.PI), COTE_MAX / (2 * Math.max(demiLargeur, demiHauteur)));
            int l = 2 * (int) Math.round(focale * demiLargeur), h = 2 * (int) Math.round(focale * demiHauteur);
            image.create(h, l, rendu.image().type());
            masque.create(h, l, CV_8U);
            for (int debut = 0; debut < h; debut += TRANCHE) {
                int premiere = debut, lignes = Math.min(TRANCHE, h - debut);
                try (PointerScope parTranche = new PointerScope()) {
                    Mat mx = new Mat(lignes, l, CV_32F), my = new Mat(lignes, l, CV_32F);
                    FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                    IntStream.range(0, lignes).parallel().forEach(j -> {
                        double[] d = new double[2];
                        float[] vx = new float[l], vy = new float[l];
                        double y = ((premiere + j + 0.5) / h * 2 - 1) * demiHauteur;
                        for (int i = 0; i < l; i++) {
                            versSphere(((i + 0.5) / l * 2 - 1) * demiLargeur, y, d);
                            vx[i] = (float) ((d[0] / (2 * Math.PI) + 0.5) * l0 - 0.5);
                            // Le raccord ±180° impose BORDER_WRAP, qui mêlerait le sol au ciel aux pôles.
                            vy[i] = (float) Math.clamp((d[1] / Math.PI + 0.5) * h0 - 0.5, 1, h0 - 3);
                        }
                        bx.put(j * l, vx);
                        by.put(j * l, vy);
                    });
                    Range bande = new Range(debut, debut + lignes);
                    remap(rendu.image(), image.rowRange(bande), mx, my, INTER_CUBIC, BORDER_WRAP, Scalar.BLACK);
                    remap(rendu.masque(), masque.rowRange(bande), mx, my, INTER_NEAREST, BORDER_WRAP, Scalar.BLACK);
                }
            }
            return new RenduSpherique.Resultat(image, masque, rendu.couverture());
        }
    }
}
