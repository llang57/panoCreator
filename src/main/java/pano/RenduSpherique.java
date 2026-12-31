package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.opencv_stitching.MultiBandBlender;

import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Dessine la sphère en projection équirectangulaire (largeur = 360°, hauteur = 180°).
 * Chaque point du panorama provient de la photo désignée par {@link Coutures} ;
 * les frontières sont adoucies par une fusion multi-bandes, y compris au raccord ±180°.
 */
class RenduSpherique {

    static {
        BibliothequesNatives.sansFenetresOpenCv();
    }

    private static final int BANDES = 5;
    private static final int PRECISION = 64;     // la fusion calcule sur 14 bits, assez pour ne rien perdre de visible
    private static final int DEBORD = 256;       // colonnes répétées de part et d'autre du raccord
    private static final int MARGE = 96;         // contexte nécessaire à la fusion autour de chaque zone
    private static final int TRANCHE = 128;
    private static final int VIDE = Coutures.VIDE;
    /** Le rang de la photo est gardé sur un octet, où {@link Coutures#VIDE} prend une valeur. */
    static final int PHOTOS_MAX = 254;

    /** Fournit une photo à la demande, pour ne pas toutes les garder en mémoire. */
    @FunctionalInterface
    interface Source {
        /** Lit la photo de ce rang, au moment de la dessiner. */
        Mat photo(int indice) throws IOException;
    }

    /**
     * @param masque     255 là où une photo est présente, 0 ailleurs
     * @param couverture part de la sphère couverte par les photos, entre 0 et 1
     * @param bouches    nombre de fentes comblées entre les photos
     */
    record Resultat(Mat image, Mat masque, double couverture, int bouches) implements AutoCloseable {
        /** Sans fente comblée. */
        Resultat(Mat image, Mat masque, double couverture) {
            this(image, masque, couverture, 0);
        }

        @Override
        public void close() {
            image.close();
            masque.close();
        }
    }

    /** Largeur qui conserve la définition de la photo la plus fine, limitée à {@code maximum}. */
    static int largeurIdeale(AlignementSpherique.Resultat alignement, int[][] tailles, int maximum) {
        double focale = alignement.utilisees().stream()          // en pixels
                .mapToDouble(i -> alignement.objectif(i).focale() * Math.max(tailles[i][0], tailles[i][1])).max().orElse(0);
        return (int) Math.min(maximum, Math.max(512, 2 * Math.PI * focale)) / 64 * 64;
    }

    /**
     * @param tailles largeur et hauteur de chaque photo telle que fournie par la source
     * @param fin     résultat en 16 bits par couleur plutôt que 8
     */
    Resultat dessiner(Source source, int[][] tailles, AlignementSpherique.Resultat alignement,
                      Exposition exposition, Coutures coutures, int largeur, boolean fin, Suivi suivi) throws IOException {
        int hauteur = largeur / 2, n = tailles.length;
        Projection[] projections = new Projection[n];
        for (int i = 0; i < n; i++)
            if (alignement.rotations()[i] != null)
                projections[i] = new Projection(alignement.objectif(i), alignement.rotations()[i], tailles[i][0], tailles[i][1]);
        double[] sin = new double[largeur], cos = new double[largeur];
        for (int x = 0; x < largeur; x++) {
            double lon = ((x + 0.5) / largeur - 0.5) * 2 * Math.PI;
            sin[x] = Math.sin(lon);
            cos[x] = Math.cos(lon);
        }

        Mat resultat = new Mat(), presence = new Mat();
        double couverture;
        try (PointerScope memoire = new PointerScope()) {
            suivi.etape(t("Répartition des photos…"), 0);
            Mat zones = new Mat(hauteur, largeur, CV_8U);
            couverture = repartir(projections, coutures, zones.createBuffer(), sin, cos, largeur, hauteur);

            compare(zones, new Mat(new Size(1, 1), CV_8U, Scalar.all(VIDE)), presence, CMP_NE);

            MultiBandBlender fusion = new MultiBandBlender(0, BANDES, CV_32F);
            fusion.prepare(new Rect(0, 0, largeur + 2 * DEBORD, hauteur));
            for (int i = 0; i < n; i++) {
                if (projections[i] == null) continue;
                suivi.etape(t("Projection de la photo {0} sur {1}…", (i + 1), n), 0.05 + 0.8 * i / n);
                List<int[]> cadres = cadres(zones.createBuffer(), i, largeur, hauteur);
                if (cadres.isEmpty()) continue;
                try (PointerScope parPhoto = new PointerScope()) {
                    Mat photo = source.photo(i);
                    for (int[] c : cadres)
                        projeter(photo, projections[i], exposition, i, zones, c, sin, cos, largeur, hauteur, fusion);
                }
            }
            suivi.etape(t("Fusion…"), 0.87);
            Mat fusionnee = new Mat(), masque = new Mat();
            fusion.blend(fusionnee, masque);
            new Mat(fusionnee, new Rect(DEBORD, 0, largeur, hauteur))
                    .convertTo(resultat, fin ? CV_16U : CV_8U, (fin ? 65535.0 / 255 : 1) / PRECISION, 0);
        }
        int bouches = Bouchage.boucher(resultat, presence, true);
        return new Resultat(resultat, presence, bouches == 0 ? couverture : couverture(presence), bouches);
    }

    /** Part de la sphère où le masque est plein. */
    static double couverture(Mat masque) {
        int l = masque.cols(), h = masque.rows();
        double pleins = 0, total = 0;
        for (int y = 0; y < h; y++) {
            double poids = Math.cos(((y + 0.5) / h - 0.5) * Math.PI);
            total += poids;
            try (Mat ligne = masque.row(y)) {
                pleins += poids * countNonZero(ligne) / l;
            }
        }
        return pleins / total;
    }

    /**
     * Agrandit la carte des raccords à la taille finale, avec des frontières lissées ;
     * renvoie la part couverte (pondérée par la surface).
     */
    private static double repartir(Projection[] projections, Coutures coutures, ByteBuffer zones,
                                   double[] sin, double[] cos, int largeur, int hauteur) {
        double[] couverts = new double[hauteur];
        IntStream.range(0, hauteur).parallel().forEach(ligne -> {
            double lat = ((ligne + 0.5) / hauteur - 0.5) * Math.PI, y = Math.sin(lat), rayon = Math.cos(lat);
            double cy = (ligne + 0.5) * coutures.hauteur() / hauteur - 0.5;
            int y0 = (int) Math.floor(cy), haut = Math.max(0, y0), bas = Math.min(coutures.hauteur() - 1, y0 + 1);
            double[] point = new double[3], poids = new double[4];
            int[] candidats = new int[4];
            byte[] sortie = new byte[largeur];
            int compte = 0;
            for (int x = 0; x < largeur; x++) {
                double cx = (x + 0.5) * coutures.largeur() / largeur - 0.5, fx = cx - Math.floor(cx), fy = cy - y0;
                int gauche = Math.floorMod((int) Math.floor(cx), coutures.largeur()), droite = (gauche + 1) % coutures.largeur();
                candidats[0] = coutures.zone(gauche, haut);
                candidats[1] = coutures.zone(droite, haut);
                candidats[2] = coutures.zone(gauche, bas);
                candidats[3] = coutures.zone(droite, bas);
                poids[0] = (1 - fx) * (1 - fy);
                poids[1] = fx * (1 - fy);
                poids[2] = (1 - fx) * fy;
                poids[3] = fx * fy;
                double dx = rayon * sin[x], dz = rayon * cos[x], max = 0;
                int choix = VIDE;
                for (int k = 0; k < 4; k++) {
                    int c = candidats[k];
                    if (c == VIDE || c == choix) continue;
                    double total = 0;
                    for (int m = 0; m < 4; m++) if (candidats[m] == c) total += poids[m];
                    if (total > max && projections[c].projeter(dx, y, dz, point)) {
                        max = total;
                        choix = c;
                    }
                }
                if (choix == VIDE) {                       // bord d'une photo : la carte réduite y est imprécise
                    for (int i = 0; i < projections.length; i++) {
                        Projection p = projections[i];
                        if (p == null || !p.projeter(dx, y, dz, point)) continue;
                        double marge = p.marge(point[0], point[1]);
                        if (marge > max) {
                            max = marge;
                            choix = i;
                        }
                    }
                }
                sortie[x] = (byte) choix;
                if (choix != VIDE) compte++;
            }
            zones.put(ligne * largeur, sortie);
            couverts[ligne] = rayon * compte / largeur;
        });
        double total = 0, somme = 0;
        for (int l = 0; l < hauteur; l++) {
            total += Math.cos(((l + 0.5) / hauteur - 0.5) * Math.PI);
            somme += couverts[l];
        }
        return somme / total;
    }

    /** Rectangles {x, y, largeur, hauteur} du canevas élargi où la photo est utilisée, marge comprise. */
    private static List<int[]> cadres(ByteBuffer zones, int photo, int largeur, int hauteur) {
        int total = largeur + 2 * DEBORD;
        boolean[] base = new boolean[largeur];
        int haut = hauteur, bas = -1;
        byte[] ligne = new byte[largeur];
        for (int y = 0; y < hauteur; y++) {
            zones.get(y * largeur, ligne);
            boolean presente = false;
            for (int x = 0; x < largeur; x++)
                if ((ligne[x] & 0xFF) == photo) {
                    base[x] = true;
                    presente = true;
                }
            if (presente) {
                haut = Math.min(haut, y);
                bas = y;
            }
        }
        List<int[]> cadres = new ArrayList<>();
        if (bas < 0) return cadres;
        int y1 = Math.max(0, haut - MARGE), y2 = Math.min(hauteur, bas + 1 + MARGE), debut = -1, fin = -1;
        for (int x = 0; x < total; x++) {
            if (!base[Math.floorMod(x - DEBORD, largeur)]) continue;
            if (debut >= 0 && x - fin > 2 * MARGE) {
                ajouterCadre(cadres, debut, fin, y1, y2, total);
                debut = -1;
            }
            if (debut < 0) debut = x;
            fin = x;
        }
        ajouterCadre(cadres, debut, fin, y1, y2, total);
        return cadres;
    }

    private static void ajouterCadre(List<int[]> cadres, int debut, int fin, int y1, int y2, int total) {
        int x1 = Math.max(0, debut - MARGE), x2 = Math.min(total, fin + 1 + MARGE);
        cadres.add(new int[]{x1, y1, x2 - x1, y2 - y1});
    }

    private static void projeter(Mat photo, Projection projection, Exposition exposition, int indice, Mat zones,
                                 int[] cadre, double[] sin, double[] cos, int largeur, int hauteur,
                                 MultiBandBlender fusion) {
        int l = cadre[2], h = cadre[3];
        Mat image = new Mat(h, l, CV_16SC3), masque = new Mat(h, l, CV_8U);
        ShortBuffer pixels = image.createBuffer();
        ByteBuffer valides = masque.createBuffer(), attribution = zones.createBuffer();
        float[] gain = new float[3];
        for (int c = 0; c < 3; c++) gain[c] = (float) Math.exp(exposition.gains()[indice][c]);
        boolean profonde = photo.depth() == CV_16U;
        float echelle = PRECISION * (profonde ? 255f / 65535 : 1);
        double v1 = exposition.vignettage(indice)[0], v2 = exposition.vignettage(indice)[1];

        boolean[] vues = new boolean[h];
        int tranches = (h + TRANCHE - 1) / TRANCHE;
        IntStream.range(0, tranches).parallel().forEach(t -> {
            int debut = t * TRANCHE, lignes = Math.min(TRANCHE, h - debut);
            try (PointerScope memoire = new PointerScope()) {
                Mat mx = new Mat(lignes, l, CV_32F), my = new Mat(lignes, l, CV_32F), brute = new Mat();
                FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                float[] correction = new float[lignes * l], vx = new float[l], vy = new float[l];
                byte[] m = new byte[l];
                double[] point = new double[3];
                for (int y = 0; y < lignes; y++) {
                    int ligne = cadre[1] + debut + y;
                    double lat = ((ligne + 0.5) / hauteur - 0.5) * Math.PI, sy = Math.sin(lat), rayon = Math.cos(lat);
                    for (int x = 0; x < l; x++) {
                        int colonne = Math.floorMod(cadre[0] + x - DEBORD, largeur);
                        boolean dedans = projection.projeter(rayon * sin[colonne], sy, rayon * cos[colonne], point);
                        vx[x] = dedans ? (float) (point[0] - 0.5) : -1e4f;
                        vy[x] = dedans ? (float) (point[1] - 0.5) : -1e4f;
                        correction[y * l + x] = dedans ? (float) Math.exp(point[2] * (v1 + point[2] * v2)) : -1;
                        m[x] = (attribution.get(ligne * largeur + colonne) & 0xFF) == indice ? (byte) 255 : 0;
                    }
                    bx.put(y * l, vx);
                    by.put(y * l, vy);
                    valides.put((debut + y) * l, m);
                }
                remap(photo, brute, mx, my, INTER_CUBIC, BORDER_REPLICATE, Scalar.BLACK);
                byte[] octets = new byte[3 * l];
                short[] mots = new short[3 * l], sortie = new short[3 * l];
                Buffer lu = brute.createBuffer();
                for (int y = 0; y < lignes; y++) {
                    if (profonde) ((ShortBuffer) lu).get(y * 3 * l, mots);
                    else ((ByteBuffer) lu).get(y * 3 * l, octets);
                    for (int x = 0; x < l; x++) {
                        float k = correction[y * l + x];
                        for (int c = 0; c < 3; c++) {
                            int valeur = profonde ? mots[3 * x + c] & 0xFFFF : octets[3 * x + c] & 0xFF;
                            sortie[3 * x + c] = k < 0 ? 0
                                    : (short) Math.min(255 * PRECISION, valeur * echelle * k * gain[c] + 0.5f);
                        }
                    }
                    vues[debut + y] = prolonger(sortie, correction, y * l, l);
                    pixels.put((debut + y) * 3 * l, sortie);
                }
            }
        });
        prolonger(pixels, vues, 3 * l);
        fusion.feed(image, masque, new Point(cadre[0], cadre[1]));
    }

    /** De même pour les lignes entièrement hors de la photo : elles reprennent la plus proche qui ne l'est pas. */
    private static void prolonger(ShortBuffer pixels, boolean[] vues, int longueur) {
        int[] proche = new int[vues.length];
        for (int y = 0, d = -1; y < vues.length; y++) proche[y] = vues[y] ? d = y : d;
        for (int y = vues.length - 1, d = -1; y >= 0; y--) {
            if (vues[y]) d = y;
            else if (d >= 0 && (proche[y] < 0 || d - y < y - proche[y])) proche[y] = d;
        }
        IntStream.range(0, vues.length).parallel().filter(y -> !vues[y] && proche[y] >= 0).forEach(y -> {
            short[] ligne = new short[longueur];
            pixels.get(proche[y] * longueur, ligne);
            pixels.put(y * longueur, ligne);
        });
    }

    /**
     * Hors de la photo, répète le pixel valide le plus proche de la ligne : évite un halo à la fusion.
     * Renvoie faux si la ligne n'en a aucun.
     */
    private static boolean prolonger(short[] ligne, float[] correction, int decalage, int l) {
        int dernier = -1;
        for (int x = 0; x < l; x++) {
            if (correction[decalage + x] >= 0) {
                if (dernier < 0) for (int k = 0; k < x; k++) System.arraycopy(ligne, 3 * x, ligne, 3 * k, 3);
                dernier = x;
            } else if (dernier >= 0) System.arraycopy(ligne, 3 * dernier, ligne, 3 * x, 3);
        }
        return dernier >= 0;
    }
}
