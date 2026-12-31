package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.DoubleIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.bytedeco.opencv.opencv_stitching.MultiBandBlender;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_calib3d.RANSAC;
import static org.bytedeco.opencv.global.opencv_calib3d.findHomography;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Réunit les photos d'une surface plate (carte, affiche, fresque), prises en se déplaçant devant elle.
 * Chaque photo est redressée par une perspective : l'appareil n'a pas besoin d'être bien en face.
 */
final class MosaiquePlate {

    /**
     * Calage indépendant de la résolution. Le grand côté de chaque photo vaut 1, l'origine est en son centre.
     *
     * @param versPlan matrice 3×3 photo → surface, par lignes ; null si la photo n'est pas raccordée
     * @param erreur   écart médian des points communs, en fraction du grand côté de la photo
     * @param retenus  part des points communs qui s'accordent avec ce calage
     * @param gains    logarithme du gain, [photo][canal BGR]
     */
    record Calage(double[][] versPlan, double erreur, double retenus, double[][] gains) {
        /** Rangs des photos placées, dans l'ordre. */
        Set<Integer> utilisees() {
            Set<Integer> s = new TreeSet<>();
            for (int i = 0; i < versPlan.length; i++) if (versPlan[i] != null) s.add(i);
            return s;
        }
    }

    /** Points communs de deux photos, une fois les faux écartés ; {@code relative} mène de j à i. */
    private record Lien(int i, int j, double[][] couples, double[] relative) {
    }

    private static final double SEUIL = 0.004;
    private static final int LIENS_MIN = 12, COUPLES_MAX = 120;
    private static final int BANDES = 5, PRECISION = 64, MARGE = 96;
    private static final long PIXELS_MAX = 16384L * 8192;

    private MosaiquePlate() {
    }

    // ---- Calage ----

    /** Null si moins de deux photos se raccordent. */
    static Calage caler(int n, List<double[][]> couples, List<int[]> paires) {
        List<Lien> liens = new ArrayList<>();
        int total = 0;
        for (int k = 0; k < paires.size(); k++) {
            total += couples.get(k).length;
            Lien l = valider(paires.get(k)[0], paires.get(k)[1], couples.get(k));
            if (l != null) liens.add(l);
        }
        if (liens.isEmpty()) return null;
        double[][] g = placer(n, liens);
        List<Lien> utiles = liens.stream().filter(l -> g[l.i] != null && g[l.j] != null).toList();
        ajuster(g, utiles);
        mettreDeFace(g);
        double[] ecarts = utiles.stream().flatMapToDouble(l -> Arrays.stream(l.couples).mapToDouble(c -> ecart(g, l, c))).sorted().toArray();
        return new Calage(g, ecarts[ecarts.length / 2], (double) Arrays.stream(ecarts).filter(e -> e < SEUIL).count() / total, new double[n][3]);
    }

    private static Lien valider(int i, int j, double[][] couples) {
        if (couples.length < LIENS_MIN) return null;
        try (PointerScope memoire = new PointerScope()) {
            Mat de = new Mat(couples.length, 1, CV_64FC2), vers = new Mat(couples.length, 1, CV_64FC2), bons = new Mat();
            DoubleBuffer a = de.createBuffer(), b = vers.createBuffer();
            for (double[] c : couples) {
                b.put(c[0]).put(c[1]);
                a.put(c[2]).put(c[3]);
            }
            Mat h = findHomography(de, vers, RANSAC, SEUIL, bons, 3000, 0.999);
            if (h == null || h.empty()) return null;
            double[] r = new double[9];
            h.<DoubleBuffer>createBuffer().get(r);
            ByteBuffer v = bons.createBuffer();
            double[][] gardes = IntStream.range(0, couples.length).filter(k -> v.get(k) != 0).mapToObj(k -> couples[k]).toArray(double[][]::new);
            // Une perspective à huit inconnues s'ajuste à presque n'importe quoi : exiger bien plus de points.
            if (gardes.length < LIENS_MIN || gardes.length < 0.3 * couples.length || !raisonnable(r)) return null;
            return new Lien(i, j, gardes, r);
        }
    }

    /** Ni miroir, ni photo repliée sur elle-même, ni échelle démesurée. */
    private static boolean raisonnable(double[] h) {
        for (int k = 0; k < 4; k++) {
            double x = (k & 1) - 0.5, y = (k >> 1) - 0.5, w = h[6] * x + h[7] * y + h[8];
            double echelle = determinant(h) / (w * w * w);
            if (w * h[8] <= 0 || echelle < 0.1 || echelle > 10) return false;
        }
        return true;
    }

    /** De proche en proche depuis la photo la mieux entourée, par les ressemblances les plus nombreuses. */
    private static double[][] placer(int n, List<Lien> liens) {
        double[][] meilleur = new double[n][];
        int record = 0;
        double[] poids = new double[n];
        for (Lien l : liens) {
            poids[l.i] += l.couples.length;
            poids[l.j] += l.couples.length;
        }
        for (int depart : IntStream.range(0, n).boxed().sorted((a, b) -> Double.compare(poids[b], poids[a])).mapToInt(i -> i).toArray()) {
            if (meilleur[depart] != null) continue;            // déjà dans un groupe examiné
            double[][] g = new double[n][];
            g[depart] = Rotation.identite();
            int places = 1;
            while (true) {
                Lien suivant = null;
                for (Lien l : liens)
                    if ((g[l.i] == null) != (g[l.j] == null) && (suivant == null || l.couples.length > suivant.couples.length)) suivant = l;
                if (suivant == null) break;
                if (g[suivant.i] != null) g[suivant.j] = normer(Rotation.produit(g[suivant.i], suivant.relative));
                else g[suivant.i] = normer(Rotation.produit(g[suivant.j], inverse(suivant.relative)));
                places++;
            }
            if (places > record) {
                record = places;
                meilleur = g;
            }
        }
        return meilleur;
    }

    /** Ajuste toutes les photos ensemble (Levenberg-Marquardt), la première placée restant fixe. */
    private static void ajuster(double[][] g, List<Lien> liens) {
        int fixe = IntStream.range(0, g.length).filter(i -> g[i] != null && Arrays.equals(g[i], Rotation.identite())).findFirst().orElse(0);
        int[] rang = new int[g.length];
        int m = 0;
        for (int i = 0; i < g.length; i++) rang[i] = g[i] == null || i == fixe ? -1 : 8 * m++;
        if (m == 0) return;
        int taille = 8 * m;
        double amorti = 1e-3, cout = cout(g, liens);
        for (int tour = 0; tour < 40; tour++) {
            double[] a = new double[taille * taille], b = new double[taille];
            for (Lien l : liens) accumuler(g, l, rang, a, b, taille);
            boolean progres = false;
            for (int essai = 0; essai < 6 && !progres; essai++) {
                double[] pas = resoudre(a, b, taille, amorti);
                double[][] suite = g.clone();
                for (int i = 0; i < g.length; i++) {
                    if (rang[i] < 0) continue;
                    suite[i] = g[i].clone();
                    for (int k = 0; k < 8; k++) suite[i][k] += pas[rang[i] + k];
                }
                double nouveau = cout(suite, liens);
                if (nouveau < cout) {
                    progres = cout - nouveau > 1e-7 * cout;
                    System.arraycopy(suite, 0, g, 0, g.length);
                    cout = nouveau;
                    amorti = Math.max(1e-9, amorti / 10);
                    if (!progres) return;
                } else amorti *= 10;
            }
            if (!progres) return;
        }
    }

    private static final double HUBER = 0.0015;

    private static double cout(double[][] g, List<Lien> liens) {
        return liens.parallelStream().mapToDouble(l -> {
            double s = 0;
            int pas = pas(l);
            for (int k = 0; k < l.couples.length; k += pas) {
                double e = ecart(g, l, l.couples[k]);
                s += pas * (e < HUBER ? e * e : HUBER * (2 * e - HUBER));
            }
            return s;
        }).sum();
    }

    private static int pas(Lien l) {
        return (l.couples.length + COUPLES_MAX - 1) / COUPLES_MAX;
    }

    private static void accumuler(double[][] g, Lien l, int[] rang, double[] a, double[] b, int taille) {
        int pas = pas(l), ri = rang[l.i], rj = rang[l.j];
        double[][] jac = new double[2][16];
        int[] col = new int[16];
        for (int k = 0; k < 8; k++) {
            col[k] = ri < 0 ? -1 : ri + k;
            col[8 + k] = rj < 0 ? -1 : rj + k;
        }
        for (int n = 0; n < l.couples.length; n += pas) {
            double[] c = l.couples[n];
            double[] p = derivees(g[l.i], c[0], c[1], jac, 0, 1), q = derivees(g[l.j], c[2], c[3], jac, 8, -1);
            double ex = p[0] - q[0], ey = p[1] - q[1], e = Math.hypot(ex, ey), w = pas * (e < HUBER ? 1 : HUBER / e);
            for (int u = 0; u < 16; u++) {
                if (col[u] < 0) continue;
                b[col[u]] -= w * (jac[0][u] * ex + jac[1][u] * ey);
                for (int v = 0; v < 16; v++)
                    if (col[v] >= 0) a[col[u] * taille + col[v]] += w * (jac[0][u] * jac[0][v] + jac[1][u] * jac[1][v]);
            }
        }
    }

    /** Image de (u, v), et ses dérivées par rapport aux huit coefficients libres. */
    private static double[] derivees(double[] h, double u, double v, double[][] jac, int debut, int signe) {
        double w = h[6] * u + h[7] * v + h[8], x = (h[0] * u + h[1] * v + h[2]) / w, y = (h[3] * u + h[4] * v + h[5]) / w;
        double[] entree = {u, v, 1};
        for (int k = 0; k < 3; k++) {
            jac[0][debut + k] = signe * entree[k] / w;
            jac[1][debut + k] = 0;
            jac[0][debut + 3 + k] = 0;
            jac[1][debut + 3 + k] = signe * entree[k] / w;
            if (k == 2) break;
            jac[0][debut + 6 + k] = -signe * x * entree[k] / w;
            jac[1][debut + 6 + k] = -signe * y * entree[k] / w;
        }
        return new double[]{x, y};
    }

    private static double[] resoudre(double[] a, double[] b, int taille, double amorti) {
        try (PointerScope memoire = new PointerScope()) {
            Mat ma = new Mat(taille, taille, CV_64F), mb = new Mat(taille, 1, CV_64F), mx = new Mat();
            double[] amortie = a.clone();
            for (int k = 0; k < taille; k++) amortie[k * taille + k] = a[k * taille + k] * (1 + amorti) + 1e-12;
            ma.<DoubleBuffer>createBuffer().put(amortie);
            mb.<DoubleBuffer>createBuffer().put(b);
            double[] x = new double[taille];
            if (solve(ma, mb, mx, DECOMP_CHOLESKY)) mx.<DoubleBuffer>createBuffer().get(x);
            return x;
        }
    }

    /**
     * La photo de départ était peut-être de travers : choisit la surface vue de face en moyenne par toutes les
     * photos, leur horizontale à plat.
     */
    private static void mettreDeFace(double[][] g) {
        double[] c = Rotation.identite();
        for (int tour = 0; tour < 3; tour++) {
            // Cherche p, q annulant au mieux la perspective de [1 0 0; 0 1 0; p q 1] × G au centre de chaque photo.
            double aa = 0, ab = 0, bb = 0, ra = 0, rb = 0;
            for (double[] h : g) {
                if (h == null) continue;
                double[] t = Rotation.produit(c, h);
                for (int k = 0; k < 2; k++) {
                    double s = 1 / t[8], x = s * (t[k] - t[2] * t[6 + k] * s), y = s * (t[3 + k] - t[5] * t[6 + k] * s), r = s * t[6 + k];
                    aa += x * x;
                    ab += x * y;
                    bb += y * y;
                    ra -= x * r;
                    rb -= y * r;
                }
            }
            double det = aa * bb - ab * ab;
            if (det < 1e-12) break;
            c = Rotation.produit(new double[]{1, 0, 0, 0, 1, 0, (ra * bb - rb * ab) / det, (rb * aa - ra * ab) / det, 1}, c);
        }
        double sx = 0, sy = 0;
        for (double[] h : g) {
            if (h == null) continue;
            double[] t = normer(Rotation.produit(c, h));
            sx += t[0] - t[2] * t[6];
            sy += t[3] - t[5] * t[6];
        }
        double n = Math.hypot(sx, sy);
        if (n > 1e-9) c = Rotation.produit(new double[]{sx / n, sy / n, 0, -sy / n, sx / n, 0, 0, 0, 1}, c);
        for (int i = 0; i < g.length; i++) if (g[i] != null) g[i] = normer(Rotation.produit(c, g[i]));
    }

    private static double ecart(double[][] g, Lien l, double[] c) {
        double[] p = appliquer(g[l.i], c[0], c[1]), q = appliquer(g[l.j], c[2], c[3]);
        return Math.hypot(p[0] - q[0], p[1] - q[1]);
    }

    /** Image du point (u, v) par la perspective {@code h}. */
    static double[] appliquer(double[] h, double u, double v) {
        double w = h[6] * u + h[7] * v + h[8];
        return new double[]{(h[0] * u + h[1] * v + h[2]) / w, (h[3] * u + h[4] * v + h[5]) / w};
    }

    private static double[] normer(double[] h) {
        return Arrays.stream(h).map(x -> x / h[8]).toArray();
    }

    private static double determinant(double[] m) {
        return m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6]);
    }

    /** Matrice 3×3 inverse. */
    static double[] inverse(double[] m) {
        double d = determinant(m);
        return new double[]{(m[4] * m[8] - m[5] * m[7]) / d, (m[2] * m[7] - m[1] * m[8]) / d, (m[1] * m[5] - m[2] * m[4]) / d,
                (m[5] * m[6] - m[3] * m[8]) / d, (m[0] * m[8] - m[2] * m[6]) / d, (m[2] * m[3] - m[0] * m[5]) / d,
                (m[3] * m[7] - m[4] * m[6]) / d, (m[1] * m[6] - m[0] * m[7]) / d, (m[0] * m[4] - m[1] * m[3]) / d};
    }

    // ---- Dessin ----

    /** Place de l'image finale sur la surface : {@code echelle} pixels par unité, coin en haut à gauche en (x, y). */
    private record Toile(double echelle, double x, double y, int largeur, int hauteur) {
    }

    /** Garde la finesse moyenne des photos, dans la limite de {@code coteMax}. */
    private static Toile toile(Calage calage, int[][] tailles, int coteMax) {
        return toile(calage, tailles, coteMax, PIXELS_MAX);
    }

    private static Toile toile(Calage calage, int[][] tailles, double coteMax, double pixelsMax) {
        double g = Double.MAX_VALUE, h = g, d = -g, b = -g, finesse = 0;
        for (int i : calage.utilisees()) {
            double[] v = calage.versPlan[i];
            double cote = Math.max(tailles[i][0], tailles[i][1]), l = tailles[i][0] / cote / 2, k = tailles[i][1] / cote / 2;
            for (int c = 0; c < 4; c++) {
                double[] p = appliquer(v, (c & 1) == 0 ? -l : l, (c & 2) == 0 ? -k : k);
                g = Math.min(g, p[0]);
                d = Math.max(d, p[0]);
                h = Math.min(h, p[1]);
                b = Math.max(b, p[1]);
            }
            finesse += Math.log(cote / Math.sqrt(determinant(v) / Math.pow(v[8], 3)));
        }
        double echelle = Math.exp(finesse / calage.utilisees().size());
        echelle = Math.min(Math.min(echelle, coteMax / Math.max(d - g, b - h)), Math.sqrt(pixelsMax / ((d - g) * (b - h))));
        return new Toile(echelle, g, h, Math.max(1, (int) ((d - g) * echelle)), Math.max(1, (int) ((b - h) * echelle)));
    }

    /** Largeur et hauteur du résultat, dont le grand côté ne dépasse pas {@code coteMax}. */
    static int[] taille(Calage calage, int[][] tailles, int coteMax) {
        Toile t = toile(calage, tailles, coteMax);
        return new int[]{t.largeur, t.hauteur};
    }

    /** Matrice de l'image finale vers les pixels de la photo, le centre d'un pixel ayant des coordonnées entières. */
    private static double[] versPhoto(Calage calage, Toile t, int i, int[] taille) {
        double cote = Math.max(taille[0], taille[1]);
        double[] plan = {1 / t.echelle, 0, t.x + 0.5 / t.echelle, 0, 1 / t.echelle, t.y + 0.5 / t.echelle, 0, 0, 1};
        double[] pixels = {cote, 0, taille[0] / 2.0 - 0.5, 0, cote, taille[1] / 2.0 - 0.5, 0, 0, 1};
        return Rotation.produit(pixels, Rotation.produit(inverse(calage.versPlan[i]), plan));
    }

    /** Égalise la luminosité des photos d'après leurs zones communes. */
    static Calage harmoniser(Calage calage, List<Mat> reduites) {
        int n = reduites.size();
        int[][] tailles = reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
        Toile t = toile(calage, tailles, 500);
        double[][] somme = new double[n * n][3];
        int[] compte = new int[n * n];
        try (PointerScope memoire = new PointerScope()) {
            float[][] vues = new float[n][];
            for (int i : calage.utilisees()) {
                double reduction = Math.min(1, t.echelle / Math.max(tailles[i][0], tailles[i][1]) * 1.5);
                Mat petite = new Mat(), projetee = new Mat();
                resize(reduites.get(i), petite, new Size(Math.max(8, (int) (tailles[i][0] * reduction)), Math.max(8, (int) (tailles[i][1] * reduction))), 0, 0, INTER_AREA);
                petite.convertTo(petite, CV_32F);
                warpPerspective(petite, projetee, matrice(versPhoto(calage, t, i, new int[]{petite.cols(), petite.rows()})),
                        new Size(t.largeur, t.hauteur), INTER_LINEAR | WARP_INVERSE_MAP, BORDER_CONSTANT, Scalar.all(-1000));
                vues[i] = new float[3 * t.largeur * t.hauteur];
                projetee.<FloatBuffer>createBuffer().get(vues[i]);
            }
            for (int i = 0; i < n; i++)
                for (int j = i + 1; j < n; j++) {
                    if (vues[i] == null || vues[j] == null) continue;
                    for (int p = 0; p < vues[i].length; p += 3) {
                        if (!nette(vues[i], p) || !nette(vues[j], p)) continue;
                        compte[i * n + j]++;
                        for (int c = 0; c < 3; c++) somme[i * n + j][c] += Math.log(vues[i][p + c] / vues[j][p + c]);
                    }
                }
        }
        double[][] gains = new double[n][3];
        for (int tour = 0; tour < 200; tour++)                 // relaxation : chaque photo rejoint la moyenne de ses voisines
            for (int i = 0; i < n; i++)
                for (int c = 0; c < 3; c++) {
                    double s = 0, poids = 0;
                    for (int j = 0; j < n; j++) {
                        int k = i < j ? i * n + j : j * n + i;
                        if (i == j || compte[k] == 0) continue;
                        s += compte[k] * gains[j][c] - (i < j ? 1 : -1) * somme[k][c];
                        poids += compte[k];
                    }
                    if (poids > 0) gains[i][c] = s / (poids * 1.02);      // rappel vers zéro : l'ensemble ne dérive pas
                }
        return new Calage(calage.versPlan, calage.erreur, calage.retenus, gains);
    }

    /** Ni bord, ni ombre bouchée, ni zone brûlée. */
    private static boolean nette(float[] v, int p) {
        for (int c = 0; c < 3; c++) if (!(v[p + c] >= 12 && v[p + c] <= 245)) return false;
        return true;
    }

    private static Mat matrice(double[] m) {
        Mat r = new Mat(3, 3, CV_64F);
        try (DoubleIndexer x = r.createIndexer()) {
            for (int k = 0; k < 9; k++) x.put(k / 3, k % 3, m[k]);
        }
        return r;
    }

    /** Forme attendue par OpenCV pour une valeur par canal. */
    private static Mat parCanal(double b, double v, double r) {
        Mat m = new Mat(4, 1, CV_64F);
        m.<DoubleBuffer>createBuffer().put(new double[]{b, v, r, 0});
        return m;
    }

    /** @param fin résultat en 16 bits par couleur plutôt que 8 */
    static RenduSpherique.Resultat dessiner(Calage calage, RenduSpherique.Source source, int[][] tailles, int coteMax,
                                            boolean fin, Suivi suivi) throws IOException {
        Toile t = toile(calage, tailles, coteMax);
        var brut = assembler(calage, source, tailles, Fenetre.entiere(t.largeur, t.hauteur), fin, suivi);
        return new RenduSpherique.Resultat(brut.image(), brut.masque(), 1, Bouchage.boucher(brut.image(), brut.masque(), false));
    }

    /** Taille de l'image qui garde tous les détails, sans limite de mémoire ; {@code coteMax} pour en imposer une. */
    static int[] tailleDetaillee(Calage calage, int[][] tailles, double coteMax) {
        Toile t = toile(calage, tailles, coteMax, Double.MAX_VALUE);
        return new int[]{t.largeur, t.hauteur};
    }

    /** Dessine la partie {@code f} de l'image, dont la taille entière fixe la finesse, sans combler les fentes. */
    static RenduSpherique.Resultat assembler(Calage calage, RenduSpherique.Source source, int[][] tailles, Fenetre f, boolean fin, Suivi suivi) throws IOException {
        Toile entiere = toile(calage, tailles, Math.max(f.largeur(), f.hauteur()), Double.MAX_VALUE);
        // La taille est arrondie : l'échelle exacte vient de la largeur demandée.
        double agrandi = entiere.echelle * Math.max(f.largeur(), f.hauteur()) / Math.max(entiere.largeur, entiere.hauteur);
        Toile t = new Toile(agrandi, entiere.x + f.x() / agrandi, entiere.y + f.y() / agrandi, f.l(), f.h());
        int l = t.largeur, h = t.hauteur;
        double[][] vers = new double[tailles.length][];
        for (int i : calage.utilisees()) vers[i] = versPhoto(calage, t, i, tailles[i]);
        List<Integer> photos = calage.utilisees().stream().filter(i -> visible(vers[i], tailles[i], l, h)).toList();
        Mat resultat = new Mat(), presence = new Mat();
        try (PointerScope memoire = new PointerScope()) {
            Mat zones = new Mat(h, l, CV_16U);
            int[][] cadres = repartir(photos, vers, tailles, zones.createBuffer(), l, h);
            compare(zones, new Mat(new Size(1, 1), CV_16U, Scalar.all(Coutures.VIDE)), presence, CMP_NE);
            MultiBandBlender fusion = new MultiBandBlender(0, BANDES, CV_32F);
            fusion.prepare(new Rect(0, 0, l, h));
            int faites = 0;
            for (int i : photos) {
                suivi.etape(t("Redressement de la photo {0} sur {1}…", ++faites, photos.size()), 0.85 * faites / photos.size());
                int[] c = cadres[i];
                if (c[2] < c[0]) continue;                        // entièrement cachée par ses voisines
                int x = Math.max(0, c[0] - MARGE), y = Math.max(0, c[1] - MARGE), cl = Math.min(l, c[2] + 1 + MARGE) - x, ch = Math.min(h, c[3] + 1 + MARGE) - y;
                try (PointerScope parPhoto = new PointerScope()) {
                    Mat photo = source.photo(i), image = new Mat(), masque = new Mat();
                    double[] decale = Rotation.produit(vers[i], new double[]{1, 0, x, 0, 1, y, 0, 0, 1});
                    // Le bord est prolongé plutôt que noir : il éviterait sinon un halo à la fusion.
                    warpPerspective(photo, image, matrice(decale), new Size(cl, ch), INTER_CUBIC | WARP_INVERSE_MAP, BORDER_REPLICATE, Scalar.BLACK);
                    double echelle = PRECISION * (photo.depth() == CV_16U ? 255.0 / 65535 : 1);
                    image.convertTo(image, CV_32F, echelle, 0);
                    double[] k = calage.gains[i];
                    multiply(image, parCanal(Math.exp(k[0]), Math.exp(k[1]), Math.exp(k[2])), image);
                    min(image, parCanal(255 * PRECISION, 255 * PRECISION, 255 * PRECISION), image);
                    image.convertTo(image, CV_16S);
                    compare(new Mat(zones, new Rect(x, y, cl, ch)), new Mat(new Size(1, 1), CV_16U, Scalar.all(i)), masque, CMP_EQ);
                    fusion.feed(image, masque, new Point(x, y));
                }
            }
            suivi.etape(t("Fusion…"), 0.87);
            Mat fusionnee = new Mat(), masque = new Mat();
            fusion.blend(fusionnee, masque);
            fusionnee.convertTo(resultat, fin ? CV_16U : CV_8U, (fin ? 65535.0 / 255 : 1) / PRECISION, 0);
        }
        return new RenduSpherique.Resultat(resultat, presence, 1, 0, f);
    }

    /** Vrai si la photo touche une image de cette taille ; {@code vers} mène de l'image à la photo. */
    private static boolean visible(double[] vers, int[] taille, int l, int h) {
        double[] inverse = inverse(vers);
        double g = Double.MAX_VALUE, y1 = g, d = -g, y2 = -g;
        for (int c = 0; c < 4; c++) {
            double[] p = appliquer(inverse, (c & 1) * taille[0], (c >> 1) * taille[1]);
            g = Math.min(g, p[0]);
            d = Math.max(d, p[0]);
            y1 = Math.min(y1, p[1]);
            y2 = Math.max(y2, p[1]);
        }
        return g < l + 2 && d > -2 && y1 < h + 2 && y2 > -2;
    }

    /** Donne chaque point à la photo dont il est le plus loin du bord ; renvoie le rectangle utilisé de chacune. */
    private static int[][] repartir(List<Integer> photos, double[][] vers, int[][] tailles, ShortBuffer zones, int l, int h) {
        int n = tailles.length;
        int[][] lignes = new int[h][];
        IntStream.range(0, h).parallel().forEach(y -> {
            short[] sortie = new short[l];
            int[] bords = new int[2 * n];
            for (int i = 0; i < n; i++) bords[2 * i] = l;
            for (int x = 0; x < l; x++) {
                int choix = Coutures.VIDE;
                double max = 0;
                for (int i : photos) {
                    double[] m = vers[i];
                    double w = m[6] * x + m[7] * y + m[8];
                    if (w * m[8] <= 0) continue;
                    double px = (m[0] * x + m[1] * y + m[2]) / w + 0.5, py = (m[3] * x + m[4] * y + m[5]) / w + 0.5;
                    double marge = Math.min(Math.min(px, tailles[i][0] - px), Math.min(py, tailles[i][1] - py)) / Math.max(tailles[i][0], tailles[i][1]);
                    if (marge > max) {
                        max = marge;
                        choix = i;
                    }
                }
                sortie[x] = (short) choix;
                if (choix == Coutures.VIDE) continue;
                bords[2 * choix] = Math.min(bords[2 * choix], x);
                bords[2 * choix + 1] = Math.max(bords[2 * choix + 1], x);
            }
            zones.put(y * l, sortie);
            lignes[y] = bords;
        });
        int[][] cadres = new int[n][];
        for (int i = 0; i < n; i++) {
            cadres[i] = new int[]{l, h, -1, -1};
            for (int y = 0; y < h; y++) {
                if (lignes[y][2 * i] == l) continue;
                cadres[i][0] = Math.min(cadres[i][0], lignes[y][2 * i]);
                cadres[i][2] = Math.max(cadres[i][2], lignes[y][2 * i + 1]);
                cadres[i][1] = Math.min(cadres[i][1], y);
                cadres[i][3] = y;
            }
        }
        return cadres;
    }
}
