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
 * @param place partie de la sphère décrite ; il n'y a rien ailleurs
 * @param zones indice de la photo, ou {@link #VIDE}
 */
record Coutures(Fenetre place, short[] zones) {

    static final int VIDE = 65535;
    private static final int LARGEUR = 1024;
    /** En dessous de cet angle, en degrés, les photos seraient trop petites sur une carte de cette largeur : elle est agrandie. */
    private static final double ANGLE = 30;
    private static final int CASES_MAX = 4_000_000;
    private static final int TOURS = 2;
    private static final int INVALIDE = 600;       // coût au bord d'une photo, où le raccord est imposé
    private static final int LONGUEUR = 6;         // préfère les raccords courts
    private static final double CENTRE = 6;        // préfère le centre des photos, plus net que les bords

    /** Largeur de la carte de la sphère entière. */
    int largeur() {
        return place.largeur();
    }

    /** Hauteur de la carte de la sphère entière. */
    int hauteur() {
        return place.hauteur();
    }

    /** Photo qui montre ce point de la carte de la sphère entière. */
    int zone(int x, int y) {
        int c = Math.floorMod(x - place.x(), place.largeur()), l = y - place.y();
        return c >= place.l() || l < 0 || l >= place.h() ? VIDE : zones[l * place.l() + c] & 0xFFFF;
    }

    /** Partie de la sphère où il y a des photos, avec un peu de vide autour ; élargie si le centre choisi doit rester au milieu. */
    Fenetre.Zone etendue(Cadrage cadrage) {
        int g = Integer.MAX_VALUE, h = g, d = -1, b = -1;
        for (int y = place.y(); y < place.y() + place.h(); y++)
            for (int k = 0; k < place.l(); k++) {
                if ((zones[(y - place.y()) * place.l() + k] & 0xFFFF) == VIDE) continue;
                int x = Math.floorMod(place.x() + k, largeur());
                g = Math.min(g, x);
                d = Math.max(d, x + 1);
                h = Math.min(h, y);
                b = Math.max(b, y + 1);
            }
        if (d < 0) return Fenetre.Zone.ENTIERE;
        // Assez de vide pour que Bouchage n'y voie pas une fente entre deux photos.
        int marge = Math.max(4, (d - g) / 150 + 2);
        return new Fenetre.Zone(Math.max(0, (double) (g - marge) / largeur()), Math.max(0, (double) (h - marge) / hauteur()),
                Math.min(1, (double) (d + marge) / largeur()), Math.min(1, (double) (b + marge) / hauteur()))
                .centrer(cadrage.centreHorizontal(), cadrage.centreVertical());
    }

    /** Colonnes où il y a des photos, sans regarder cette part de la hauteur en haut et en bas. */
    boolean[] colonnes(double part) {
        boolean[] occupees = new boolean[largeur()];
        for (int y = Math.max(place.y(), (int) (part * hauteur())); y < Math.min(place.y() + place.h(), (int) ((1 - part) * hauteur())); y++)
            for (int k = 0; k < place.l(); k++)
                if ((zones[(y - place.y()) * place.l() + k] & 0xFFFF) != VIDE) occupees[Math.floorMod(place.x() + k, largeur())] = true;
        return occupees;
    }

    private static double[] direction(double x, double y, int largeur, int hauteur) {
        double lat = ((y + 0.5) / hauteur - 0.5) * Math.PI, lon = ((x + 0.5) / largeur - 0.5) * 2 * Math.PI;
        return new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)};
    }

    /** Case {colonne, ligne} qui contient cette direction. */
    private static int[] place(double[] d, int largeur, int hauteur) {
        int x = (int) Math.floor((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * largeur);
        int y = (int) ((Math.asin(Math.clamp(d[1], -1, 1)) / Math.PI + 0.5) * hauteur);
        return new int[]{Math.floorMod(x, largeur), Math.min(y, hauteur - 1)};
    }

    /** Carte du même panorama après une rotation. */
    Coutures tourner(double[] rotation) {
        int largeur = largeur(), hauteur = hauteur();
        int[] bords = IntStream.range(0, place.h()).parallel().mapToObj(k -> {
            int[] b = {largeur, hauteur, -1, -1};
            for (int c = 0; c < place.l(); c++) {
                if ((zones[k * place.l() + c] & 0xFFFF) == VIDE) continue;
                int[] p = place(Rotation.appliquer(rotation, direction(place.x() + c, place.y() + k, largeur, hauteur)), largeur, hauteur);
                b = new int[]{Math.min(b[0], p[0]), Math.min(b[1], p[1]), Math.max(b[2], p[0]), Math.max(b[3], p[1])};
            }
            return b;
        }).reduce(new int[]{largeur, hauteur, -1, -1}, (a, b) -> new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])});
        if (bords[2] < 0) return this;
        // Près des pôles, deux cases voisines s'écartent beaucoup : tout le tour y est gardé.
        boolean pole = bords[1] < 8 || bords[3] >= hauteur - 8;
        int x = pole ? 0 : Math.max(0, bords[0] - 3), y = Math.max(0, bords[1] - 3);
        Fenetre f = new Fenetre(largeur, hauteur, x, y, (pole ? largeur : Math.min(largeur, bords[2] + 4)) - x, Math.min(hauteur, bords[3] + 4) - y);
        short[] sortie = new short[f.l() * f.h()];
        double[] inverse = Rotation.transposee(rotation);
        IntStream.range(0, f.h()).parallel().forEach(k -> {
            for (int c = 0; c < f.l(); c++) {
                int[] p = place(Rotation.appliquer(inverse, direction(f.x() + c, f.y() + k, largeur, hauteur)), largeur, hauteur);
                sortie[k * f.l() + c] = (short) zone(p[0], p[1]);
            }
        });
        return new Coutures(f, sortie);
    }

    /**
     * Photo projetée sur la carte, dans le rectangle qui la contient.
     *
     * @param couleurs 3 octets par case
     * @param marges   distance au bord, négative hors de la photo
     */
    private record Vue(Fenetre place, byte[] couleurs, float[] marges) {
        /** Rang de cette case de la sphère, ou -1 si elle est hors du rectangle. */
        int rang(int x, int y) {
            int c = Math.floorMod(x - place.x(), place.largeur()), l = y - place.y();
            return c >= place.l() || l < 0 || l >= place.h() ? -1 : l * place.l() + c;
        }
    }

    /** @param masques par indice de photo ; les photos sans masque n'y sont pas */
    static Coutures calculer(List<Mat> photos, AlignementSpherique.Resultat alignement,
                             Exposition exposition, Map<Integer, Masque> masques, Suivi suivi) {
        int n = photos.size();
        double angle = alignement.optiques().stream().mapToDouble(Objectif::angleDeVue).min().orElse(ANGLE);
        int l = LARGEUR * Math.max(1, (int) Math.ceil(ANGLE / Math.max(0.1, angle)));
        Fenetre f = reunir(photos, alignement, l);
        while (l > LARGEUR && (long) f.l() * f.h() > CASES_MAX) {
            l = Math.max(LARGEUR, l / 2 / LARGEUR * LARGEUR);
            f = reunir(photos, alignement, l);
        }
        Vue[] vues = new Vue[n];
        for (int i = 0; i < n; i++) {
            if (alignement.rotations()[i] == null) continue;
            suivi.etape(t("Recherche des raccords…"), 0.3 * i / n);
            vues[i] = projeter(photos.get(i), i, alignement, exposition, l);
        }
        if (!masques.isEmpty()) masquer(photos, alignement, masques, vues, f);
        Coutures carte = new Coutures(f, new short[f.l() * f.h()]);
        Arrays.fill(carte.zones, (short) VIDE);
        float[] max = new float[carte.zones.length];
        for (int i = 0; i < n; i++) {
            if (vues[i] == null) continue;
            int photo = i;
            Vue v = vues[i];
            IntStream.range(0, v.place.h()).parallel().forEach(y -> {
                for (int x = 0; x < v.place.l(); x++) {
                    float marge = v.marges[y * v.place.l() + x];
                    if (marge <= 0) continue;
                    int p = carte.rang(v.place.x() + x, v.place.y() + y);
                    if (marge > max[p]) {
                        max[p] = marge;
                        carte.zones[p] = (short) photo;
                    }
                }
            });
        }
        // Chaque photo tente à son tour d'étendre sa zone, tant que l'ensemble y gagne.
        for (int tour = 0; tour < TOURS; tour++) {
            boolean change = false;
            for (int i = 0; i < n; i++) {
                suivi.etape(t("Recherche des raccords…"), 0.3 + 0.7 * (tour * n + i) / (TOURS * n));
                if (vues[i] != null) change |= carte.etendre(i, vues);
            }
            if (!change) break;
        }
        return carte;
    }

    private int rang(int x, int y) {
        return (y - place.y()) * place.l() + Math.floorMod(x - place.x(), place.largeur());
    }

    private static Projection projection(int i, Mat photo, AlignementSpherique.Resultat alignement) {
        return new Projection(alignement.objectif(i), alignement.rotations()[i], photo.cols(), photo.rows());
    }

    /** Partie de la sphère qui contient toutes les photos placées. */
    private static Fenetre reunir(List<Mat> photos, AlignementSpherique.Resultat alignement, int largeur) {
        int g = Integer.MAX_VALUE, h = g, d = Integer.MIN_VALUE, b = d;
        for (int i : alignement.utilisees()) {
            Fenetre f = projection(i, photos.get(i), alignement).fenetre(largeur);
            g = Math.min(g, f.x());
            d = Math.max(d, f.x() + f.l());
            h = Math.min(h, f.y());
            b = Math.max(b, f.y() + f.h());
        }
        if (d < g) return Fenetre.entiere(largeur, largeur / 2);
        return d - g >= largeur ? new Fenetre(largeur, largeur / 2, 0, h, largeur, b - h) : new Fenetre(largeur, largeur / 2, g, h, d - g, b - h);
    }

    /**
     * Rend chaque photo indisponible là où un masque l'écarte. L'algorithme éloigne alors de lui-même les raccords
     * du bord du masque. Un endroit que rien d'autre ne montre garde sa photo : mieux vaut un défaut qu'un trou noir.
     */
    private static void masquer(List<Mat> photos, AlignementSpherique.Resultat alignement, Map<Integer, Masque> masques, Vue[] vues, Fenetre f) {
        byte[][] teintes = new byte[vues.length][];
        masques.forEach((i, masque) -> {
            if (vues[i] != null) teintes[i] = teintes(projection(i, photos.get(i), alignement), photos.get(i), masque, vues[i].place);
        });
        IntStream.range(0, f.h()).parallel().forEach(k -> {
            int y = f.y() + k;
            for (int x = f.x(); x < f.x() + f.l(); x++) {
                boolean gardee = false, libre = false;
                for (int i = 0; i < vues.length; i++) {
                    int p = vues[i] == null ? -1 : vues[i].rang(x, y);
                    if (p < 0 || vues[i].marges[p] <= 0) continue;
                    byte t = teintes[i] == null ? Masque.RIEN : teintes[i][p];
                    gardee |= t == Masque.GARDER;
                    libre |= t != Masque.EFFACER;
                }
                if (!libre) continue;
                for (int i = 0; i < vues.length; i++) {
                    int p = vues[i] == null ? -1 : vues[i].rang(x, y);
                    if (p < 0) continue;
                    byte t = teintes[i] == null ? Masque.RIEN : teintes[i][p];
                    if (t == Masque.EFFACER || gardee && t != Masque.GARDER) vues[i].marges[p] = -1;
                }
            }
        });
    }

    /** Masque d'une photo projeté sur une partie de la carte. */
    private static byte[] teintes(Projection projection, Mat photo, Masque masque, Fenetre f) {
        byte[] sortie = new byte[f.l() * f.h()];
        double largeur = photo.cols(), hauteur = photo.rows();
        IntStream.range(0, f.h()).parallel().forEach(y -> {
            double[] point = new double[3];
            for (int x = 0; x < f.l(); x++) {
                double[] d = direction(f.x() + x, f.y() + y, f.largeur(), f.hauteur());
                if (projection.projeter(d[0], d[1], d[2], point)) sortie[y * f.l() + x] = masque.teinte(point[0] / largeur, point[1] / hauteur);
            }
        });
        return sortie;
    }

    /** Part de la sphère que l'utilisateur voulait effacer, mais que rien ne remplace. */
    double nonRemplace(List<Mat> photos, AlignementSpherique.Resultat alignement, Map<Integer, Masque> masques) {
        double[] surface = new double[1];
        masques.forEach((i, masque) -> {
            if (alignement.rotations()[i] == null) return;
            Projection projection = projection(i, photos.get(i), alignement);
            Fenetre f = projection.fenetre(largeur());
            byte[] teintes = teintes(projection, photos.get(i), masque, f);
            for (int p = 0; p < teintes.length; p++) {
                int y = f.y() + p / f.l();
                if (teintes[p] == Masque.EFFACER && zone(f.x() + p % f.l(), y) == i)
                    surface[0] += Math.cos(((y + 0.5) / hauteur() - 0.5) * Math.PI) * Math.PI / 2 / largeur() / hauteur();
            }
        });
        return surface[0];
    }

    private static Vue projeter(Mat photo, int i, AlignementSpherique.Resultat alignement, Exposition exposition, int largeur) {
        try (PointerScope memoire = new PointerScope()) {
            // Réduite à la finesse de la carte, pour comparer des moyennes et non des pixels isolés.
            double cote = Math.max(photo.cols(), photo.rows());
            double e = largeur / (2 * Math.PI * alignement.objectif(i).focale()) / cote;
            e = Math.min(1, Math.max(e, 64 / cote));
            Mat petite = new Mat();
            resize(photo, petite, new Size(Math.max(1, (int) Math.round(photo.cols() * e)),
                    Math.max(1, (int) Math.round(photo.rows() * e))), 0, 0, INTER_AREA);
            int pl = petite.cols();
            byte[] pixels = new byte[3 * pl * petite.rows()];
            petite.<ByteBuffer>createBuffer().get(pixels);
            Projection projection = projection(i, petite, alignement);
            Fenetre f = projection(i, photo, alignement).fenetre(largeur);
            Vue vue = new Vue(f, new byte[3 * f.l() * f.h()], new float[f.l() * f.h()]);
            double[] gains = exposition.gains()[i], v = exposition.vignettage(i);
            IntStream.range(0, f.h()).parallel().forEach(y -> {
                double[] point = new double[3];
                for (int x = 0; x < f.l(); x++) {
                    double[] d = direction(f.x() + x, f.y() + y, largeur, f.hauteur());
                    int p = y * f.l() + x;
                    if (!projection.projeter(d[0], d[1], d[2], point)) {
                        vue.marges[p] = -1;
                        continue;
                    }
                    vue.marges[p] = (float) Math.max(1e-6, projection.marge(point[0], point[1]));
                    int s = 3 * ((int) point[1] * pl + (int) point[0]);
                    for (int c = 0; c < 3; c++)
                        vue.couleurs[3 * p + c] = (byte) Math.min(255, (pixels[s + c] & 0xFF)
                                * Math.exp(gains[c] + point[2] * (v[0] + point[2] * v[1])));
                }
            });
            return vue;
        }
    }

    /** Une expansion en cours de calcul : les cases que la photo {@code a} pourrait prendre, et ce que coûte chaque choix. */
    private record Expansion(int a, Vue[] vues, int[] noeud, int[] garder, int[] prendre, CoupeMinimale coupe) {
    }

    /** Expansion optimale de la photo {@code a} (coupe minimale) ; renvoie vrai si la carte a changé. */
    private boolean etendre(int a, Vue[] vues) {
        Vue v = vues[a];
        Fenetre f = v.place;
        int[] noeud = new int[f.l() * f.h()];
        Arrays.fill(noeud, -1);
        int n = 0;
        for (int p = 0; p < noeud.length; p++)
            if (v.marges[p] > 0 && zone(f.x() + p % f.l(), f.y() + p / f.l()) != a) noeud[p] = n++;
        if (n == 0) return false;

        Expansion e = new Expansion(a, vues, noeud, new int[n], new int[n], new CoupeMinimale(n, 2 * n));
        // Une colonne et une ligne de plus, avant : leurs cases ont des voisines dans le rectangle.
        int gauche = f.tour() ? 0 : -1;
        for (int k = f.y() > 0 ? -1 : 0; k < f.h(); k++)
            for (int c = gauche; c < f.l(); c++) {
                int x = f.x() + c, y = f.y() + k, zp = zone(x, y), p = c < 0 || k < 0 ? -1 : noeud[k * f.l() + c];
                if (p >= 0) {
                    e.garder[p] += preference(vues[zp].marges[vues[zp].rang(x, y)]);
                    e.prendre[p] += preference(v.marges[k * f.l() + c]);
                }
                if (zp == VIDE) continue;
                voisins(e, x, y, zp, x + 1, y);                    // la carte boucle à ±180°
                if (y + 1 < hauteur()) voisins(e, x, y, zp, x, y + 1);
            }
        for (int k = 0; k < n; k++) e.coupe.choix(k, e.garder[k], e.prendre[k]);
        boolean[] pris = e.coupe.couper();
        boolean change = false;
        for (int p = 0; p < noeud.length; p++)
            if (noeud[p] >= 0 && pris[noeud[p]]) {
                zones[rang(f.x() + p % f.l(), f.y() + p / f.l())] = (short) a;
                change = true;
            }
        return change;
    }

    private static int preference(float marge) {
        return (int) (CENTRE * (1 - Math.min(1, 4 * marge)));
    }

    private void voisins(Expansion e, int xp, int yp, int zp, int xq, int yq) {
        int rp = e.vues[e.a].rang(xp, yp), rq = e.vues[e.a].rang(xq, yq), np = rp < 0 ? -1 : e.noeud[rp], nq = rq < 0 ? -1 : e.noeud[rq];
        if (np < 0 && nq < 0) return;
        int zq = zone(xq, yq);
        if (zq == VIDE) return;
        int actuel = cout(zp, zq, xp, yp, xq, yq, e.vues);
        int siQ = cout(zp, e.a, xp, yp, xq, yq, e.vues), siP = cout(e.a, zq, xp, yp, xq, yq, e.vues);
        if (np >= 0 && nq >= 0) {
            // actuel + (siP - actuel)·p - siP·q + (siQ + siP - actuel)·(1 - p)·q
            ajouter(e.garder, e.prendre, np, siP - actuel);
            ajouter(e.garder, e.prendre, nq, -siP);
            e.coupe.separation(np, nq, Math.max(0, siQ + siP - actuel));
        } else if (np >= 0) {
            e.garder[np] += actuel;
            e.prendre[np] += siP;
        } else {
            e.garder[nq] += actuel;
            e.prendre[nq] += siQ;
        }
    }

    private static void ajouter(int[] garder, int[] prendre, int k, int cout) {
        if (cout >= 0) prendre[k] += cout;
        else garder[k] -= cout;
    }

    /** Visibilité d'une frontière entre p (photo i) et q (photo j). */
    private static int cout(int i, int j, int xp, int yp, int xq, int yq, Vue[] vues) {
        return i == j ? 0 : LONGUEUR + difference(vues[i], vues[j], xp, yp) + difference(vues[i], vues[j], xq, yq);
    }

    private static int difference(Vue i, Vue j, int x, int y) {
        int p = i.rang(x, y), q = j.rang(x, y);
        if (p < 0 || q < 0 || i.marges[p] <= 0 || j.marges[q] <= 0) return INVALIDE;
        int d = 0;
        for (int c = 0; c < 3; c++) d += Math.abs((i.couleurs[3 * p + c] & 0xFF) - (j.couleurs[3 * q + c] & 0xFF));
        return d;
    }
}
