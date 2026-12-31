package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Size;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_AREA;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

/**
 * Carte réduite de la sphère indiquant quelle photo montrer à chaque endroit.
 * Les frontières passent là où les photos voisines se ressemblent : elles contournent
 * les objets proches ou en mouvement au lieu de les couper.
 *
 * @param zones indice de la photo, ou {@link #VIDE}
 */
record Coutures(int largeur, int hauteur, byte[] zones) {

    static final int VIDE = 255;
    private static final int LARGEUR = 1024;
    private static final int TOURS = 2;
    private static final int INVALIDE = 600;       // coût au bord d'une photo, où le raccord est imposé
    private static final int LONGUEUR = 6;         // préfère les raccords courts
    private static final double CENTRE = 6;        // préfère le centre des photos, plus net que les bords

    /** Photo qui montre ce point du rendu. */
    int zone(int x, int y) {
        return zones[y * largeur + x] & 0xFF;
    }

    /** Carte du même panorama après une rotation. */
    Coutures tourner(double[] rotation) {
        byte[] sortie = new byte[zones.length];
        double[] inverse = Rotation.transposee(rotation);
        IntStream.range(0, hauteur).parallel().forEach(y -> {
            double lat = ((y + 0.5) / hauteur - 0.5) * Math.PI;
            for (int x = 0; x < largeur; x++) {
                double lon = ((x + 0.5) / largeur - 0.5) * 2 * Math.PI;
                double[] d = Rotation.appliquer(inverse,
                        new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)});
                int sx = (int) Math.floor((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * largeur);
                int sy = (int) ((Math.asin(Math.clamp(d[1], -1, 1)) / Math.PI + 0.5) * hauteur);
                sortie[y * largeur + x] = zones[Math.min(sy, hauteur - 1) * largeur + Math.floorMod(sx, largeur)];
            }
        });
        return new Coutures(largeur, hauteur, sortie);
    }

    /** @param masques par indice de photo ; les photos sans masque n'y sont pas */
    static Coutures calculer(List<Mat> photos, AlignementSpherique.Resultat alignement,
                             Exposition exposition, Map<Integer, Masque> masques, Suivi suivi) {
        int l = LARGEUR, h = LARGEUR / 2, n = photos.size();
        byte[][] vues = new byte[n][];               // photos projetées, 3 octets par pixel
        float[][] marges = new float[n][];           // distance au bord, négative hors de la photo
        for (int i = 0; i < n; i++) {
            if (alignement.rotations()[i] == null) continue;
            suivi.etape(t("Recherche des raccords…"), 0.3 * i / n);
            vues[i] = new byte[3 * l * h];
            marges[i] = new float[l * h];
            projeter(photos.get(i), i, alignement, exposition, l, h, vues[i], marges[i]);
        }
        if (!masques.isEmpty()) masquer(photos, alignement, masques, marges, l, h);
        byte[] zones = new byte[l * h];
        IntStream.range(0, l * h).parallel().forEach(p -> {
            int choix = VIDE;
            float max = 0;
            for (int i = 0; i < n; i++)
                if (marges[i] != null && marges[i][p] > max) {
                    max = marges[i][p];
                    choix = i;
                }
            zones[p] = (byte) choix;
        });
        // Chaque photo tente à son tour d'étendre sa zone, tant que l'ensemble y gagne.
        for (int tour = 0; tour < TOURS; tour++) {
            boolean change = false;
            for (int i = 0; i < n; i++) {
                suivi.etape(t("Recherche des raccords…"), 0.3 + 0.7 * (tour * n + i) / (TOURS * n));
                if (vues[i] != null) change |= etendre(i, zones, vues, marges, l, h);
            }
            if (!change) break;
        }
        return new Coutures(l, h, zones);
    }

    /**
     * Rend chaque photo indisponible là où un masque l'écarte. L'algorithme éloigne alors de lui-même les raccords
     * du bord du masque. Un endroit que rien d'autre ne montre garde sa photo : mieux vaut un défaut qu'un trou noir.
     */
    private static void masquer(List<Mat> photos, AlignementSpherique.Resultat alignement, Map<Integer, Masque> masques,
                                float[][] marges, int l, int h) {
        int n = marges.length;
        byte[][] teintes = new byte[n][];
        masques.forEach((i, masque) -> {
            if (marges[i] != null) teintes[i] = teintes(photos.get(i), i, alignement, masque, l, h);
        });
        IntStream.range(0, l * h).parallel().forEach(p -> {
            boolean gardee = false, libre = false;
            for (int i = 0; i < n; i++) {
                if (marges[i] == null || marges[i][p] <= 0) continue;
                byte t = teintes[i] == null ? Masque.RIEN : teintes[i][p];
                gardee |= t == Masque.GARDER;
                libre |= t != Masque.EFFACER;
            }
            if (!libre) return;
            for (int i = 0; i < n; i++) {
                if (marges[i] == null) continue;
                byte t = teintes[i] == null ? Masque.RIEN : teintes[i][p];
                if (t == Masque.EFFACER || gardee && t != Masque.GARDER) marges[i][p] = -1;
            }
        });
    }

    /** Masque d'une photo projeté sur la carte. */
    private static byte[] teintes(Mat photo, int i, AlignementSpherique.Resultat alignement, Masque masque, int l, int h) {
        byte[] sortie = new byte[l * h];
        Projection projection = new Projection(alignement.objectif(i), alignement.rotations()[i], photo.cols(), photo.rows());
        IntStream.range(0, h).parallel().forEach(y -> {
            double lat = ((y + 0.5) / h - 0.5) * Math.PI;
            double[] point = new double[3];
            for (int x = 0; x < l; x++) {
                double lon = ((x + 0.5) / l - 0.5) * 2 * Math.PI;
                if (projection.projeter(Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon), point))
                    sortie[y * l + x] = masque.teinte(point[0] / photo.cols(), point[1] / photo.rows());
            }
        });
        return sortie;
    }

    /** Part de la sphère que l'utilisateur voulait effacer, mais que rien ne remplace. */
    double nonRemplace(List<Mat> photos, AlignementSpherique.Resultat alignement, Map<Integer, Masque> masques) {
        double[] surface = new double[1];
        masques.forEach((i, masque) -> {
            if (alignement.rotations()[i] == null) return;
            byte[] teintes = teintes(photos.get(i), i, alignement, masque, largeur, hauteur);
            for (int p = 0; p < teintes.length; p++)
                if (teintes[p] == Masque.EFFACER && (zones[p] & 0xFF) == i)
                    surface[0] += Math.cos(((p / largeur + 0.5) / hauteur - 0.5) * Math.PI) * Math.PI / 2 / teintes.length;
        });
        return surface[0];
    }

    private static void projeter(Mat photo, int i, AlignementSpherique.Resultat alignement, Exposition exposition,
                                 int l, int h, byte[] vue, float[] marge) {
        try (PointerScope memoire = new PointerScope()) {
            // Réduite à la finesse de la carte, pour comparer des moyennes et non des pixels isolés.
            double cote = Math.max(photo.cols(), photo.rows());
            double e = l / (2 * Math.PI * alignement.objectif(i).focale()) / cote;
            e = Math.min(1, Math.max(e, 64 / cote));
            Mat petite = new Mat();
            resize(photo, petite, new Size(Math.max(1, (int) Math.round(photo.cols() * e)),
                    Math.max(1, (int) Math.round(photo.rows() * e))), 0, 0, INTER_AREA);
            int pl = petite.cols();
            byte[] pixels = new byte[3 * pl * petite.rows()];
            petite.<ByteBuffer>createBuffer().get(pixels);
            Projection projection = new Projection(alignement.objectif(i), alignement.rotations()[i], pl, petite.rows());
            double[] gains = exposition.gains()[i], v = exposition.vignettage(i);
            IntStream.range(0, h).parallel().forEach(y -> {
                double lat = ((y + 0.5) / h - 0.5) * Math.PI;
                double[] point = new double[3];
                for (int x = 0; x < l; x++) {
                    double lon = ((x + 0.5) / l - 0.5) * 2 * Math.PI;
                    int p = y * l + x;
                    if (!projection.projeter(Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon), point)) {
                        marge[p] = -1;
                        continue;
                    }
                    marge[p] = (float) Math.max(1e-6, projection.marge(point[0], point[1]));
                    int s = 3 * ((int) point[1] * pl + (int) point[0]);
                    for (int c = 0; c < 3; c++)
                        vue[3 * p + c] = (byte) Math.min(255, (pixels[s + c] & 0xFF)
                                * Math.exp(gains[c] + point[2] * (v[0] + point[2] * v[1])));
                }
            });
        }
    }

    /** Expansion optimale de la photo {@code a} (coupe minimale) ; renvoie vrai si la carte a changé. */
    private static boolean etendre(int a, byte[] zones, byte[][] vues, float[][] marges, int l, int h) {
        int[] noeud = new int[l * h];
        Arrays.fill(noeud, -1);
        int n = 0;
        for (int p = 0; p < noeud.length; p++)
            if (marges[a][p] > 0 && (zones[p] & 0xFF) != a) noeud[p] = n++;
        if (n == 0) return false;

        int[] garder = new int[n], prendre = new int[n];
        CoupeMinimale coupe = new CoupeMinimale(n, 2 * n);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < l; x++) {
                int p = y * l + x, zp = zones[p] & 0xFF;
                if (noeud[p] >= 0) {
                    garder[noeud[p]] += preference(marges[zp][p]);
                    prendre[noeud[p]] += preference(marges[a][p]);
                }
                if (zp == VIDE) continue;
                voisins(a, p, y * l + (x + 1) % l, noeud, garder, prendre, zones, vues, marges, coupe);   // boucle à ±180°
                if (y + 1 < h) voisins(a, p, p + l, noeud, garder, prendre, zones, vues, marges, coupe);
            }
        for (int k = 0; k < n; k++) coupe.choix(k, garder[k], prendre[k]);
        boolean[] pris = coupe.couper();
        boolean change = false;
        for (int p = 0; p < noeud.length; p++)
            if (noeud[p] >= 0 && pris[noeud[p]]) {
                zones[p] = (byte) a;
                change = true;
            }
        return change;
    }

    private static int preference(float marge) {
        return (int) (CENTRE * (1 - Math.min(1, 4 * marge)));
    }

    private static void voisins(int a, int p, int q, int[] noeud, int[] garder, int[] prendre, byte[] zones,
                                byte[][] vues, float[][] marges, CoupeMinimale coupe) {
        int zp = zones[p] & 0xFF, zq = zones[q] & 0xFF, np = noeud[p], nq = noeud[q];
        if (zq == VIDE || np < 0 && nq < 0) return;
        int actuel = cout(zp, zq, p, q, vues, marges);
        int siQ = cout(zp, a, p, q, vues, marges), siP = cout(a, zq, p, q, vues, marges);
        if (np >= 0 && nq >= 0) {
            // actuel + (siP - actuel)·p - siP·q + (siQ + siP - actuel)·(1 - p)·q
            ajouter(garder, prendre, np, siP - actuel);
            ajouter(garder, prendre, nq, -siP);
            coupe.separation(np, nq, Math.max(0, siQ + siP - actuel));
        } else if (np >= 0) {
            garder[np] += actuel;
            prendre[np] += siP;
        } else {
            garder[nq] += actuel;
            prendre[nq] += siQ;
        }
    }

    private static void ajouter(int[] garder, int[] prendre, int k, int cout) {
        if (cout >= 0) prendre[k] += cout;
        else garder[k] -= cout;
    }

    /** Visibilité d'une frontière entre p (photo i) et q (photo j). */
    private static int cout(int i, int j, int p, int q, byte[][] vues, float[][] marges) {
        return i == j ? 0 : LONGUEUR + difference(i, j, p, vues, marges) + difference(i, j, q, vues, marges);
    }

    private static int difference(int i, int j, int p, byte[][] vues, float[][] marges) {
        if (marges[i][p] <= 0 || marges[j][p] <= 0) return INVALIDE;
        int d = 0;
        for (int c = 3 * p; c < 3 * p + 3; c++) d += Math.abs((vues[i][c] & 0xFF) - (vues[j][c] & 0xFF));
        return d;
    }
}
