package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Range;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.nio.FloatBuffer;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Projection choisie avec son réglage. Le rendu est toujours fait en équirectangulaire, puis converti :
 * coutures et fusion ne dépendent pas de la projection.
 * Les coordonnées planes ont pour unité la focale et pour origine le centre de l'image, y vers le bas.
 *
 * @param reglage en degrés ou en pourcentage, voir {@link ProjectionSortie#enDegres}
 */
record MiseAPlat(ProjectionSortie type, double reglage) {

    private static final int COTE_MAX = 16384;
    private static final int TRANCHE = 256;

    /** Ramène le réglage dans les bornes de la projection. */
    MiseAPlat {
        reglage = Math.clamp(reglage, type.min, type.max);
    }

    /** Avec le réglage de départ. */
    MiseAPlat(ProjectionSortie type) {
        this(type, type.depart);
    }

    /** Vrai si le rendu équirectangulaire est gardé tel quel. */
    boolean directe() {
        return type.directe();
    }

    /** Image centrée sur le sol ou le ciel, et non sur l'horizon. */
    boolean planete() {
        return type == ProjectionSortie.PLANETE || type == ProjectionSortie.TUNNEL;
    }

    @Override
    public String toString() {
        return type.toString();
    }

    /** Étendue de l'image de part et d'autre du centre : plus loin, elle s'étirerait à l'infini. */
    double demiLargeur() {
        return switch (type) {
            case CYLINDRIQUE -> Math.toRadians(reglage / 2);
            case PLANE -> Math.tan(Math.toRadians(reglage / 2));
            case PANINI -> {
                double lon = lonMaxPanini();
                yield (recul() + 1) * Math.sin(lon) / (recul() + Math.cos(lon));
            }
            case PLANETE, TUNNEL -> 200 / reglage;           // l'horizon est un cercle de rayon 2
            default -> Math.PI;
        };
    }

    /** Plus grande hauteur montrée au-dessus du centre, dans l'unité des coordonnées planes. */
    double demiHauteur() {
        return switch (type) {
            case CYLINDRIQUE, PANINI -> Math.tan(Math.toRadians(60));
            case PLANE -> Math.tan(Math.toRadians(65));
            case PLANETE, TUNNEL -> demiLargeur();
            default -> Math.PI / 2;
        };
    }

    /** Recul du point de vue de Panini : 0 donne la projection plane, 1 la forme classique, 2 resserre les côtés. */
    private double recul() {
        return reglage / 100;
    }

    private double lonMaxPanini() {
        return Math.toRadians(65 + 45 * Math.min(1, recul()));
    }

    /** Taille en pixels de l'image entière tirée d'une sphère large de {@code largeur} pixels. */
    int[] taille(int largeur) {
        return cible(largeur, Fenetre.Zone.ENTIERE, COTE_MAX).taille();
    }

    /**
     * Partie {@code zone} de l'image tirée d'une sphère large de {@code largeur} pixels. Elle n'a jamais plus de pixels qu'une
     * sphère large de {@code largeurMax}, 0 pour ne pas la limiter.
     */
    Fenetre cible(int largeur, Fenetre.Zone zone, int largeurMax) {
        if (directe()) return zone.dans(largeur, largeur / 2);
        double finesse = planete() ? 0.5 : 1;                // une planète est agrandie deux fois à l'horizon
        double focale = finesse * largeur / (2 * Math.PI);
        if (largeurMax > 0)
            focale = Math.min(focale, zone.entiere() ? COTE_MAX / (2 * Math.max(demiLargeur(), demiHauteur()))
                    : zone.echelle(2 * demiLargeur(), 2 * demiHauteur(), largeurMax / 2.0 * largeurMax, RenduSpherique.COTE_MAX));
        return zone.dans(2 * (int) Math.round(focale * demiLargeur()), 2 * (int) Math.round(focale * demiHauteur()));
    }

    /** Partie de l'image où ce rendu a des pixels ; élargie si le centre choisi doit rester au milieu. */
    Fenetre.Zone zone(RenduSpherique.Resultat rendu, Cadrage cadrage) {
        Fenetre f = rendu.place();
        if (directe()) return f.zone();
        if (f.entiere()) return Fenetre.Zone.ENTIERE;
        int pas = Math.max(1, Math.max(f.l(), f.h()) / 400);
        double g = 1, h = 1, d = 0, b = 0;
        try (UByteIndexer m = rendu.masque().createIndexer()) {
            for (int j = 0; j < f.h(); j += pas)
                for (int i = 0; i < f.l(); i += pas) {
                    if (m.get(j, i) == 0) continue;
                    double lon = ((f.x() + i + 0.5) / f.largeur() - 0.5) * 2 * Math.PI, lat = ((f.y() + j + 0.5) / f.hauteur() - 0.5) * Math.PI;
                    double[] p = versImage(lon, lat);
                    if (p == null) p = new double[]{lon < 0 ? 0 : 1, lat < 0 ? 0 : 1};      // la vue continue jusqu'au bord de l'image
                    g = Math.min(g, p[0]);
                    d = Math.max(d, p[0]);
                    h = Math.min(h, p[1]);
                    b = Math.max(b, p[1]);
                }
        }
        if (d <= g || b <= h) return Fenetre.Zone.ENTIERE;
        double x = 0.03 * (d - g), y = 0.03 * (b - h);        // entre deux points examinés
        return new Fenetre.Zone(Math.max(0, g - x), Math.max(0, h - y), Math.min(1, d + x), Math.min(1, b + y))
                .centrer(cadrage.centreHorizontal(), cadrage.centreVertical());
    }

    /** Longitude et latitude, en radians, y en bas, du point (x, y) de l'image. */
    void versSphere(double x, double y, double[] sortie) {
        switch (type) {
            case CYLINDRIQUE -> {
                sortie[0] = x;
                sortie[1] = Math.atan(y);
            }
            case PANINI -> {
                double d = recul(), k = x * x / ((d + 1) * (d + 1));
                double cos = (Math.sqrt(Math.max(0, 1 + k * (1 - d * d))) - k * d) / (k + 1);
                double s = (d + 1) / (d + cos);
                sortie[0] = Math.atan2(x, s * cos);
                sortie[1] = Math.atan(y / s);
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
        return planete() || directe() || versImage(lon, lat) != null;
    }

    /** Point (u, v) de l'image entière, de 0 à 1, qui montre cette direction ; null si elle est hors de l'image. */
    double[] versImage(double lon, double lat) {
        double x, y;
        switch (type) {
            case CYLINDRIQUE -> {
                x = lon;
                y = Math.tan(lat);
            }
            case PANINI -> {
                if (Math.abs(lon) > lonMaxPanini() + 1e-9) return null;
                double s = (recul() + 1) / (recul() + Math.cos(lon));
                x = s * Math.sin(lon);
                y = s * Math.tan(lat);
            }
            case PLANE -> {
                if (Math.cos(lon) <= 0) return null;
                x = Math.tan(lon);
                y = Math.tan(lat) / Math.cos(lon);
            }
            case PLANETE, TUNNEL -> {
                boolean sol = type == ProjectionSortie.PLANETE;
                double r = 2 * Math.tan((Math.PI / 2 + (sol ? -lat : lat)) / 2);
                x = r * Math.sin(lon);
                y = r * Math.cos(lon) * (sol ? -1 : 1);
            }
            default -> {
                x = lon;
                y = lat;
            }
        }
        return Math.abs(x) <= demiLargeur() + 1e-9 && Math.abs(y) <= demiHauteur()
                ? new double[]{(x / demiLargeur() + 1) / 2, (y / demiHauteur() + 1) / 2} : null;
    }

    /** Position dans le rendu équirectangulaire, de 0 à 1, du point (u, v) de l'image entière, de 0 à 1. */
    double[] versRendu(double u, double v) {
        if (directe()) return new double[]{u, v};
        double[] d = new double[2];
        versSphere((2 * u - 1) * demiLargeur(), (2 * v - 1) * demiHauteur(), d);
        return new double[]{d[0] / (2 * Math.PI) + 0.5, d[1] / Math.PI + 0.5};
    }

    /** Part de la surface photographiée que cette projection laisse hors de l'image, entre 0 et 1. */
    double perte(RenduSpherique.Resultat rendu) {
        if (directe() || planete()) return 0;
        Mat masque = rendu.masque();
        Fenetre f = rendu.place();
        double total = 0, perdue = 0;
        int pas = Math.max(1, masque.cols() / 512);
        try (UByteIndexer m = masque.createIndexer()) {
            for (int j = pas / 2; j < masque.rows(); j += pas) {
                double lat = ((f.y() + j + 0.5) / f.hauteur() - 0.5) * Math.PI, poids = Math.cos(lat);
                for (int i = pas / 2; i < masque.cols(); i += pas) {
                    if (m.get(j, i) == 0) continue;
                    total += poids;
                    if (!montre(((f.x() + i + 0.5) / f.largeur() - 0.5) * 2 * Math.PI, lat)) perdue += poids;
                }
            }
        }
        return total == 0 ? 0 : perdue / total;
    }

    /** Largeur, en degrés, de la vue symétrique qui contiendrait toutes les photos. */
    static double etendue(RenduSpherique.Resultat rendu) {
        Mat masque = rendu.masque();
        Fenetre f = rendu.place();
        int l = masque.cols(), h = masque.rows(), pas = Math.max(1, l / 1024);
        double demi = 0;
        try (UByteIndexer m = masque.createIndexer()) {
            for (int i = 0; i < l; i += pas) {
                double ecart = Math.max(f.largeur() / 2.0 - f.x() - i, f.x() + i + 1 - f.largeur() / 2.0);
                for (int j = 0; j < h && ecart > demi; j += pas) if (m.get(j, i) != 0) demi = ecart;
            }
        }
        return Math.min(360, 720 * demi / f.largeur());
    }

    /** Convertit un rendu entier, qui est alors libéré ; le renvoie tel quel si la projection est directe. */
    RenduSpherique.Resultat appliquer(RenduSpherique.Resultat rendu) {
        return appliquer(rendu, Cadrage.NEUTRE, COTE_MAX);
    }

    /** Convertit le rendu, qui est alors libéré ; {@code largeurMax} limite les pixels comme dans {@link #cible}. */
    RenduSpherique.Resultat appliquer(RenduSpherique.Resultat rendu, Cadrage cadrage, int largeurMax) {
        if (directe()) return rendu;
        try (rendu) {
            return convertir(rendu, cible(rendu.place().largeur(), zone(rendu, cadrage), largeurMax));
        }
    }

    /** Partie d'une sphère large de {@code largeur} pixels où se trouve tout ce que montre la partie {@code f} de l'image. */
    Fenetre source(Fenetre f, int largeur) {
        int n = 32, hauteur = largeur / 2;
        double g = Double.MAX_VALUE, h = g, d = -g, b = -g;
        double[] p = new double[2];
        for (int k = 0; k < (n + 1) * (n + 1); k++) {
            double x = f.x() + (double) f.l() * (k % (n + 1)) / n, y = f.y() + (double) f.h() * (k / (n + 1)) / n;
            versSphere((2 * x / f.largeur() - 1) * demiLargeur(), (2 * y / f.hauteur() - 1) * demiHauteur(), p);
            g = Math.min(g, p[0]);
            d = Math.max(d, p[0]);
            h = Math.min(h, p[1]);
            b = Math.max(b, p[1]);
        }
        double mx = 4.0 / largeur * Math.PI + 0.01 * (d - g), my = 4.0 / largeur * Math.PI + 0.01 * (b - h);      // entre deux points examinés
        int x = (int) Math.floor(((g - mx) / (2 * Math.PI) + 0.5) * largeur), y = Math.max(0, (int) Math.floor(((h - my) / Math.PI + 0.5) * hauteur));
        int x2 = (int) Math.ceil(((d + mx) / (2 * Math.PI) + 0.5) * largeur), y2 = Math.min(hauteur, (int) Math.ceil(((b + my) / Math.PI + 0.5) * hauteur));
        return x2 - x >= largeur ? new Fenetre(largeur, hauteur, 0, y, largeur, y2 - y) : new Fenetre(largeur, hauteur, x, y, x2 - x, y2 - y);
    }

    /** Calcule la partie {@code f} de l'image ; ce que le rendu ne contient pas reste noir. */
    RenduSpherique.Resultat convertir(RenduSpherique.Resultat rendu, Fenetre f) {
        double demiLargeur = demiLargeur(), demiHauteur = demiHauteur();
        Mat image = new Mat(), masque = new Mat();            // survivent à la portée ci-dessous
        try (PointerScope memoire = new PointerScope()) {
            Fenetre place = rendu.place();
            int l = f.l(), h = f.h();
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
                        double y = ((f.y() + premiere + j + 0.5) / f.hauteur() * 2 - 1) * demiHauteur;
                        for (int i = 0; i < l; i++) {
                            versSphere(((f.x() + i + 0.5) / f.largeur() * 2 - 1) * demiLargeur, y, d);
                            vx[i] = (float) place.colonne((d[0] / (2 * Math.PI) + 0.5) * place.largeur() - 0.5);
                            vy[i] = (float) ((d[1] / Math.PI + 0.5) * place.hauteur() - 0.5 - place.y());
                            // Le raccord ±180° impose BORDER_WRAP, qui mêlerait le sol au ciel aux pôles.
                            if (place.tour()) vy[i] = Math.clamp(vy[i], 1, place.h() - 3);
                        }
                        bx.put(j * l, vx);
                        by.put(j * l, vy);
                    });
                    Range bande = new Range(debut, debut + lignes);
                    remap(rendu.image(), image.rowRange(bande), mx, my, INTER_CUBIC, place.tour() ? BORDER_WRAP : BORDER_REPLICATE, Scalar.BLACK);
                    remap(rendu.masque(), masque.rowRange(bande), mx, my, INTER_NEAREST, place.tour() ? BORDER_WRAP : BORDER_CONSTANT, Scalar.BLACK);
                }
            }
            return new RenduSpherique.Resultat(image, masque, rendu.couverture(), rendu.bouches(), f);
        }
    }
}
