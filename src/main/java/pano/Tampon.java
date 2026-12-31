package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.awt.geom.Path2D;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Défaut entouré à la souris et recouvert par un autre endroit du panorama, dont les couleurs sont ajustées au pourtour.
 * Tout est exprimé dans le repère du calage : la retouche ne dépend ni de l'orientation, ni de la projection, ni de la taille.
 *
 * @param cle         distingue deux retouches, même après un nouveau calage
 * @param essai       change à chaque fois que l'utilisateur demande un autre endroit à copier
 * @param contour     directions du tour de la zone à recouvrir
 * @param visee       direction de l'endroit à copier choisi par l'utilisateur ; null pour le chercher
 * @param deplacement rotation qui mène de la zone à l'endroit copié ; null tant qu'il n'a pas été cherché, ou s'il n'y en a pas
 * @param forme       déformation du morceau copié
 * @param bas         direction du bas quand {@code forme} a été choisie : redresser le panorama ensuite ne doit pas la changer ;
 *                    null si le morceau n'est pas déformé
 */
record Tampon(long cle, int essai, double[][] contour, double[] visee, double[] deplacement, Forme forme, double[] bas) {

    /**
     * Le morceau copié est étiré, puis mis en trapèze, puis tourné, autour de son milieu.
     *
     * @param largeur,hauteur 1 pour la taille d'origine
     * @param rotation        en degrés, positive dans le sens horaire
     * @param trapeze         de -1 (plus large en haut) à 1 (plus large en bas)
     */
    record Forme(double largeur, double hauteur, double rotation, double trapeze) {
        static final Forme NEUTRE = new Forme(1, 1, 0, 0);
        static final double ETIREMENT_MAX = 2, ROTATION_MAX = 90;
        private static final double PENTE = 0.4;

        /** Relit une forme, ramenée dans les bornes permises. */
        static Forme de(double... v) {
            return new Forme(Math.clamp(v[0], 1 / ETIREMENT_MAX, ETIREMENT_MAX), Math.clamp(v[1], 1 / ETIREMENT_MAX, ETIREMENT_MAX),
                    Math.clamp(v[2], -ROTATION_MAX, ROTATION_MAX), Math.clamp(v[3], -1, 1));
        }

        /** Point du morceau d'origine qui arrive en (x, y) une fois déformé. */
        private double[] avant(double x, double y, double rayon) {
            double a = Math.toRadians(rotation), c = Math.cos(a), s = Math.sin(a), u = c * x + s * y, v = c * y - s * x;
            double w = 1 + PENTE * trapeze * v / rayon;            // une vraie perspective : les droites restent droites
            return new double[]{u / w / largeur, v / w / hauteur};
        }
    }

    private Tampon(long cle, int essai, double[][] contour, double[] visee, double[] deplacement) {
        this(cle, essai, contour, visee, deplacement, Forme.NEUTRE, null);
    }

    private static final AtomicLong CLES = new AtomicLong();
    /** Au-delà, ce ne serait plus un défaut, et la vue à plat de la zone s'étirerait trop. */
    private static final double RAYON_MAX = Math.toRadians(40);
    private static final int POINTS = 96, TRANCHE = 64;

    @Override
    public boolean equals(Object o) {
        return o instanceof Tampon t && cle == t.cle && essai == t.essai && forme.equals(t.forme);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(31 * cle + essai);
    }

    /** null si la zone est trop grande. */
    static Tampon entourer(List<double[]> directions) {
        Tampon t = new Tampon(CLES.incrementAndGet(), 0, simplifier(directions), null, null);
        double[] c = t.centre();
        for (double[] d : t.contour) if (Rotation.scalaire(c, d) < Math.cos(RAYON_MAX)) return null;
        return t;
    }

    /** Relit une retouche enregistrée dans un projet. */
    static Tampon relire(int essai, double[][] contour, double[] visee, double[] deplacement, Forme forme, double[] bas) {
        Tampon t = entourer(List.of(contour));
        if (t == null || essai < 0) throw new IllegalArgumentException("Zone à recouvrir");
        return new Tampon(t.cle, essai, contour, visee, deplacement, forme, bas);
    }

    /** Cherche un endroit à copier différent. */
    Tampon ailleurs() {
        return new Tampon(cle, essai + 1, contour, null, null);
    }

    /** Copie l'endroit montré par l'utilisateur, déformé comme le précédent. */
    Tampon copier(double[] direction) {
        return new Tampon(cle, essai + 1, contour, direction, null, forme, bas);
    }

    /** Même retouche, dont le morceau copié prend une autre forme. */
    Tampon ajuster(Forme autre, Cadrage cadrage) {
        return new Tampon(cle, essai, contour, visee, deplacement, autre, bas != null ? bas : bas(cadrage.niveau()));
    }

    private static double[] bas(double[] niveau) {
        return Rotation.appliquer(Rotation.transposee(niveau), new double[]{0, 1, 0});
    }

    /** Même retouche, dans un repère tourné par un nouveau calage. */
    Tampon apres(double[] ancienVersNouveau) {
        double[][] tourne = new double[contour.length][];
        for (int i = 0; i < tourne.length; i++) tourne[i] = Rotation.appliquer(ancienVersNouveau, contour[i]);
        return new Tampon(cle, essai, tourne, visee == null ? null : Rotation.appliquer(ancienVersNouveau, visee), deplacement == null ? null
                : Rotation.produit(ancienVersNouveau, Rotation.produit(deplacement, Rotation.transposee(ancienVersNouveau))), forme,
                bas == null ? null : Rotation.appliquer(ancienVersNouveau, bas));
    }

    /** Contour de l'endroit copié ; null s'il n'est pas connu. */
    double[][] origine() {
        if (deplacement == null) return null;
        double[][] o = new double[contour.length][];
        Plan plan = bas == null ? null : new Plan(this, bas);
        for (int i = 0; i < o.length; i++) o[i] = Rotation.appliquer(deplacement, plan == null ? contour[i] : plan.avant(plan.aPlat(contour[i])));
        return o;
    }

    /** Direction du milieu de la zone entourée. */
    double[] centre() {
        double[] s = new double[3];
        for (double[] d : contour) for (int k = 0; k < 3; k++) s[k] += d[k];
        return Rotation.unitaire(s);
    }

    /** Points régulièrement espacés : la souris en donne beaucoup plus là où elle va lentement. */
    private static double[][] simplifier(List<double[]> d) {
        int n = d.size();
        double[] distance = new double[n + 1];
        for (int i = 0; i < n; i++) {
            double[] a = d.get(i), b = d.get((i + 1) % n);
            distance[i + 1] = distance[i] + Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
        }
        double[][] r = new double[POINTS][];
        for (int k = 0, i = 0; k < POINTS; k++) {
            double voulue = distance[n] * k / POINTS;
            while (i < n - 1 && distance[i + 1] <= voulue) i++;
            double pas = distance[i + 1] - distance[i], f = pas < 1e-12 ? 0 : (voulue - distance[i]) / pas;
            double[] a = d.get(i), b = d.get((i + 1) % n);
            r[k] = Rotation.unitaire(new double[]{a[0] + f * (b[0] - a[0]), a[1] + f * (b[1] - a[1]), a[2] + f * (b[2] - a[2])});
        }
        return r;
    }

    // ---- Pose ----

    /**
     * Recouvre chaque défaut du rendu équirectangulaire, modifié sur place, dans l'ordre où ils ont été entourés.
     * Renvoie les mêmes retouches, avec l'endroit copié pour celles qui l'attendaient.
     */
    static List<Tampon> poser(RenduSpherique.Resultat rendu, Cadrage cadrage, List<Tampon> tampons) {
        List<Tampon> poses = new ArrayList<>();
        for (Tampon t : tampons) {
            Zone zone = new Zone(t, cadrage.niveau());
            Lecteur lecteur = new Lecteur(rendu, cadrage.rotation());
            if (t.deplacement == null) {
                double[] d = t.visee != null ? zone.vers(t.visee) : zone.chercher(lecteur, t.essai);
                t = new Tampon(t.cle, t.essai, t.contour, t.visee, d, t.forme, t.bas);
            }
            poses.add(t);
            if (t.deplacement != null) zone.recouvrir(rendu, lecteur, rendu, lecteur, cadrage.rotation(), t.deplacement, null);
        }
        return poses;
    }

    /** Parties d'une sphère large de {@code largeur} pixels où se trouvent la zone à recouvrir, puis l'endroit copié, connu. */
    Fenetre[] places(Cadrage cadrage, int largeur) {
        Zone zone = new Zone(this, cadrage.niveau());
        List<double[]> d = zone.origine(cadrage.rotation(), deplacement);
        double[] milieu = d.get(d.size() / 2);
        double angle = d.stream().mapToDouble(x -> Math.acos(Math.clamp(Rotation.scalaire(x, milieu), -1, 1))).max().orElse(0);
        return new Fenetre[]{Fenetre.autour(Rotation.appliquer(cadrage.rotation(), zone.centre), 1.02 * Math.atan(zone.etendue * Math.sqrt(2)), largeur),
                Fenetre.autour(milieu, 1.05 * angle, largeur)};
    }

    /** Recouvre le défaut quand la zone et l'endroit copié sont dans deux rendus ; {@code touches} reçoit 255 là où l'image a changé. */
    void poser(RenduSpherique.Resultat rendu, RenduSpherique.Resultat origine, Cadrage cadrage, Mat touches) {
        double[] r = cadrage.rotation();
        new Zone(this, cadrage.niveau()).recouvrir(rendu, new Lecteur(rendu, r), origine, new Lecteur(origine, r), r, deplacement, touches);
    }

    /** Lit la moyenne d'une petite surface du rendu, d'après une direction du repère du calage ; valeurs de 0 à 255. */
    private static final class Lecteur {
        private final Fenetre f;
        private final ByteBuffer presence, image8;
        private final ShortBuffer image16;
        private final double[] rotation;

        Lecteur(RenduSpherique.Resultat rendu, double[] rotation) {
            f = rendu.place();
            boolean profond = rendu.image().depth() == CV_16U;
            presence = rendu.masque().createBuffer();
            image8 = profond ? null : rendu.image().createBuffer();
            image16 = profond ? rendu.image().createBuffer() : null;
            this.rotation = rotation;
        }

        /** Faux si cette direction n'a pas été photographiée. */
        boolean lire(double[] direction, double[] bgr) {
            double[] d = Rotation.appliquer(rotation, direction);
            double x = f.colonne((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * f.largeur() - 0.5), y = (Math.atan2(d[1], Math.hypot(d[0], d[2])) / Math.PI + 0.5) * f.hauteur() - 0.5;
            int l = f.l(), x0 = (int) Math.floor(x), y0 = Math.clamp((int) Math.floor(y), 0, f.hauteur() - 2);
            if (y0 < f.y() || y0 + 1 >= f.y() + f.h() || !f.tour() && (x0 < 0 || x0 + 1 >= l)) return false;
            double fx = x - x0, fy = Math.clamp(y - y0, 0, 1);
            double[] s = new double[3];
            for (int k = 0; k < 4; k++) {
                int p = (y0 - f.y() + (k >> 1)) * l + Math.floorMod(x0 + (k & 1), l);
                if (presence.get(p) == 0) return false;
                double w = ((k & 1) == 0 ? 1 - fx : fx) * ((k >> 1) == 0 ? 1 - fy : fy);
                for (int c = 0; c < 3; c++) s[c] += w * (image8 != null ? image8.get(3 * p + c) & 0xFF : (image16.get(3 * p + c) & 0xFFFF) / 257.0);
            }
            System.arraycopy(s, 0, bgr, 0, 3);
            return true;
        }
    }

    /** Plan qui touche la sphère au milieu du défaut, l'horizon à l'horizontale. */
    private static class Plan {
        final double[] centre, axeX, axeY;
        final double rayon;
        private final Forme forme;

        Plan(Tampon t, double[] bas) {
            forme = t.forme;
            centre = t.centre();
            double[] x = Rotation.vectoriel(bas, centre);
            if (Rotation.scalaire(x, x) < 1e-6) x = Rotation.vectoriel(new double[]{centre[2], centre[0], centre[1]}, centre);
            axeX = Rotation.unitaire(x);
            axeY = Rotation.vectoriel(centre, axeX);
            double max = 1e-6;
            for (double[] d : t.contour) {
                double[] p = aPlat(d);
                max = Math.max(max, Math.hypot(p[0], p[1]));
            }
            rayon = max;
        }

        final double[] aPlat(double[] d) {
            double z = Rotation.scalaire(centre, d);
            return new double[]{Rotation.scalaire(axeX, d) / z, Rotation.scalaire(axeY, d) / z};
        }

        final double[] direction(double x, double y) {
            return Rotation.unitaire(new double[]{centre[0] + x * axeX[0] + y * axeY[0], centre[1] + x * axeX[1] + y * axeY[1],
                    centre[2] + x * axeX[2] + y * axeY[2]});
        }

        /** Direction, avant le déplacement, de ce qui sera copié au point {@code p} du plan. */
        final double[] avant(double[] p) {
            double[] q = forme.avant(p[0], p[1], rayon);
            return direction(q[0], q[1]);
        }
    }

    /** Vue à plat de la zone, le défaut au milieu ; les coordonnées y vont de -etendue à etendue. */
    private static final class Zone extends Plan {
        private static final int FINE = 257, GROSSE = 65, VERS_GROSSE = (FINE - 1) / (GROSSE - 1);

        private final double[] niveau;
        private final double etendue;
        private final float[] opacite = new float[FINE * FINE];
        private final List<Integer> bord = new ArrayList<>(), dedans = new ArrayList<>();      // cases de la grille grosse

        Zone(Tampon t, double[] niveau) {
            super(t, t.bas != null ? t.bas : bas(niveau));
            this.niveau = niveau;
            etendue = 1.2 * rayon;
            tracer(java.util.Arrays.stream(t.contour).map(this::aPlat).toArray(double[][]::new));
        }

        private double position(int rang, int cote) {
            return etendue * (2.0 * rang / (cote - 1) - 1);
        }

        /** Remplit le contour, bords fondus vers l'intérieur, et range les cases qui serviront à comparer et à raccorder. */
        private void tracer(double[][] p) {
            Path2D.Double forme = new Path2D.Double(Path2D.WIND_NON_ZERO);      // une boucle qui se recoupe reste pleine
            forme.moveTo(p[0][0], p[0][1]);
            for (int i = 1; i < p.length; i++) forme.lineTo(p[i][0], p[i][1]);
            forme.closePath();
            double[] profondeur = new double[FINE * FINE];
            IntStream.range(0, FINE).parallel().forEach(j -> {
                for (int i = 0; i < FINE; i++) {
                    double x = position(i, FINE), y = position(j, FINE), min = Double.MAX_VALUE;
                    for (int k = 0; k < p.length; k++) min = Math.min(min, distance(x, y, p[k], p[(k + 1) % p.length]));
                    profondeur[j * FINE + i] = forme.contains(x, y) ? min : -min;
                }
            });
            double plusProfond = 1e-9;
            for (double d : profondeur) plusProfond = Math.max(plusProfond, d);
            double fondu = Math.min(0.1 * rayon, 0.35 * plusProfond), maille = 2 * etendue / (GROSSE - 1);
            for (int i = 0; i < opacite.length; i++) opacite[i] = (float) Math.clamp(profondeur[i] / fondu, 0, 1);
            for (int j = 0; j < GROSSE; j++)
                for (int i = 0; i < GROSSE; i++) {
                    double d = profondeur[(j * FINE + i) * VERS_GROSSE];
                    if (d > 0) dedans.add(j * GROSSE + i);
                    else if (d > -2.5 * maille) bord.add(j * GROSSE + i);
                }
        }

        private static double distance(double x, double y, double[] a, double[] b) {
            double dx = b[0] - a[0], dy = b[1] - a[1], n = dx * dx + dy * dy;
            double t = n < 1e-18 ? 0 : Math.clamp(((x - a[0]) * dx + (y - a[1]) * dy) / n, 0, 1);
            return Math.hypot(x - a[0] - t * dx, y - a[1] - t * dy);
        }

        // ---- Choix de l'endroit à copier ----

        /** Rotation qui amène le défaut sur cette direction, l'horizon restant droit. */
        double[] vers(double[] cible) {
            double[] a = Rotation.appliquer(niveau, centre), b = Rotation.appliquer(niveau, Rotation.unitaire(cible));
            double[] r;
            if (Math.abs(a[1]) > 0.87 || Math.abs(b[1]) > 0.87) {      // au sol ou au plafond, plus d'horizon : au plus court
                double[] axe = Rotation.vectoriel(a, b);
                double sinus = Math.sqrt(Rotation.scalaire(axe, axe)), k = sinus < 1e-9 ? 0 : Math.atan2(sinus, Rotation.scalaire(a, b)) / sinus;
                r = Rotation.exponentielle(k * axe[0], k * axe[1], k * axe[2]);
            } else r = Rotation.produit(viser(b), Rotation.transposee(viser(a)));
            return Rotation.produit(Rotation.transposee(niveau), Rotation.produit(r, niveau));
        }

        private static double[] viser(double[] d) {
            return Rotation.produit(Rotation.exponentielle(0, Math.atan2(d[0], d[2]), 0), Rotation.exponentielle(-Math.asin(Math.clamp(d[1], -1, 1)), 0, 0));
        }

        private record Candidat(double[] cible, double cout) {
        }

        /** Endroit voisin dont le pourtour ressemble le plus à celui du défaut ; {@code rang} : 0 pour le meilleur. */
        double[] chercher(Lecteur lecteur, int rang) {
            double[][] tour = echantillon(bord, 90), interieur = echantillon(dedans, 60);
            double[][] couleurs = new double[tour.length][];
            for (int i = 0; i < tour.length; i++) couleurs[i] = moyenne(lecteur, tour[i]);
            double angle = Math.atan(rayon);
            List<double[]> cibles = new ArrayList<>();
            for (double k : new double[]{0.3, 0.5, 0.8, 1.2, 1.7, 2.3, 3, 4, 6})
                for (int s = 0; s < 24; s++) {
                    double ecart = k * angle, phi = 2 * Math.PI * s / 24;
                    if (ecart > 1.4) continue;
                    double c = Math.cos(ecart), a = Math.sin(ecart) * Math.cos(phi), b = Math.sin(ecart) * Math.sin(phi);
                    cibles.add(new double[]{c * centre[0] + a * axeX[0] + b * axeY[0], c * centre[1] + a * axeX[1] + b * axeY[1],
                            c * centre[2] + a * axeX[2] + b * axeY[2]});
                }
            List<Candidat> tries = cibles.parallelStream().map(c -> new Candidat(c, cout(lecteur, c, tour, couleurs, interieur)))
                    .filter(c -> c.cout < Double.MAX_VALUE).sorted(Comparator.comparingDouble(Candidat::cout)).toList();
            List<Candidat> distincts = new ArrayList<>();
            for (Candidat c : tries)
                if (distincts.stream().allMatch(d -> Rotation.scalaire(d.cible, c.cible) < Math.cos(0.5 * angle))) distincts.add(c);
            if (distincts.isEmpty()) return null;
            // Les meilleurs, une fois ajustés, peuvent changer d'ordre.
            List<Candidat> fins = distincts.subList(0, Math.min(8, distincts.size())).parallelStream()
                    .map(c -> affiner(lecteur, c, tour, couleurs, interieur, angle)).sorted(Comparator.comparingDouble(Candidat::cout)).toList();
            return vers(fins.get(rang % fins.size()).cible);
        }

        /** Décale peu à peu l'endroit pour que les lignes qui traversent la zone se rejoignent. */
        private Candidat affiner(Lecteur lecteur, Candidat depart, double[][] tour, double[][] couleurs, double[][] interieur, double angle) {
            Candidat c = depart;
            for (double pas = 0.16 * angle; pas > 0.015 * angle; pas /= 2)
                for (boolean mieux = true; mieux; ) {
                    mieux = false;
                    for (int s = 0; s < 8; s++) {
                        double a = pas * Math.cos(s * Math.PI / 4), b = pas * Math.sin(s * Math.PI / 4);
                        double[] cible = Rotation.unitaire(new double[]{c.cible[0] + a * axeX[0] + b * axeY[0],
                                c.cible[1] + a * axeX[1] + b * axeY[1], c.cible[2] + a * axeX[2] + b * axeY[2]});
                        double cout = cout(lecteur, cible, tour, couleurs, interieur);
                        if (cout >= 0.999 * c.cout) continue;
                        c = new Candidat(cible, cout);
                        mieux = true;
                    }
                }
            return c;
        }

        private double[][] echantillon(List<Integer> cases, int combien) {
            int n = Math.min(combien, cases.size());
            double[][] r = new double[n][];
            for (int i = 0; i < n; i++) {
                int c = cases.get((int) ((long) i * cases.size() / n));
                r[i] = direction(position(c % GROSSE, GROSSE), position(c / GROSSE, GROSSE));
            }
            return r;
        }

        /** Couleur moyenne d'une case ; null hors des photos. */
        private double[] moyenne(Lecteur lecteur, double[] d) {
            double[] s = new double[3], p = new double[3];
            double pas = 2 * etendue / (GROSSE - 1) / 3;
            for (int k = 0; k < 9; k++) {
                double a = (k % 3 - 1) * pas, b = (k / 3 - 1) * pas;
                if (!lecteur.lire(new double[]{d[0] + a * axeX[0] + b * axeY[0], d[1] + a * axeX[1] + b * axeY[1], d[2] + a * axeX[2] + b * axeY[2]}, p))
                    return null;
                for (int c = 0; c < 3; c++) s[c] += p[c] / 9;
            }
            return s;
        }

        private double cout(Lecteur lecteur, double[] cible, double[][] tour, double[][] couleurs, double[][] interieur) {
            double[] r = vers(cible);
            double[] m = new double[3], v = new double[3], mi = new double[3], vi = new double[3], mt = new double[3], vt = new double[3];
            double[][] copies = new double[interieur.length][];
            for (int i = 0; i < interieur.length; i++) {
                double[] e = Rotation.appliquer(r, interieur[i]);
                if (recouvert(e)) return Double.MAX_VALUE;             // copierait le défaut
                double[] c = moyenne(lecteur, e);
                if (c == null) return Double.MAX_VALUE;
                copies[i] = c;
                for (int k = 0; k < 3; k++) {
                    mi[k] += c[k] / interieur.length;
                    vi[k] += c[k] * c[k] / interieur.length;
                }
            }
            int n = 0;
            for (int i = 0; i < tour.length; i++) {
                if (couleurs[i] == null) continue;
                double[] e = Rotation.appliquer(r, tour[i]), c = recouvert(e) ? null : moyenne(lecteur, e);
                if (c == null) continue;
                n++;
                for (int k = 0; k < 3; k++) {
                    double ecart = couleurs[i][k] - c[k];
                    m[k] += ecart;
                    v[k] += ecart * ecart;
                    mt[k] += c[k];
                    vt[k] += c[k] * c[k];
                }
            }
            if (n < 0.5 * tour.length) {
                long photographies = java.util.Arrays.stream(couleurs).filter(java.util.Objects::nonNull).count();
                if (n < 0.8 * photographies) return Double.MAX_VALUE;
                if (n == 0) return 1 + Math.acos(Math.clamp(Rotation.scalaire(cible, centre), -1, 1));      // trou isolé : au plus près
            }
            double cout = 1;
            for (int k = 0; k < 3; k++) {
                double moyen = m[k] / n;
                cout += v[k] / n - moyen * moyen + 0.15 * moyen * moyen;       // un écart uniforme se rattrape, un dessin différent non
                cout += 0.3 * Math.max(0, vi[k] - mi[k] * mi[k] - (vt[k] / n - mt[k] * mt[k] / n / n));
            }
            // Ni un autre objet : ses couleurs ne se retrouveraient pas autour du défaut.
            for (double[] c : copies) {
                double proche = Double.MAX_VALUE;
                for (double[] a : couleurs) {
                    if (a == null) continue;
                    double b = c[0] + m[0] / n - a[0], v1 = c[1] + m[1] / n - a[1], r1 = c[2] + m[2] / n - a[2];
                    proche = Math.min(proche, b * b + v1 * v1 + r1 * r1);
                }
                cout += 2 * proche / copies.length;
            }
            return cout * (1 + 0.04 * Math.acos(Math.clamp(Rotation.scalaire(cible, centre), -1, 1)) / Math.atan(rayon));
        }

        private boolean recouvert(double[] d) {
            if (Rotation.scalaire(centre, d) < 0.5) return false;
            double[] p = aPlat(d);
            return opacite(p[0], p[1]) > 0;
        }

        private float opacite(double x, double y) {
            double i = (x / etendue + 1) / 2 * (FINE - 1), j = (y / etendue + 1) / 2 * (FINE - 1);
            if (!(i >= 0 && j >= 0 && i < FINE - 1 && j < FINE - 1)) return 0;
            return (float) entre(opacite, FINE, 1, 0, i, j);
        }

        private static double entre(float[] v, int cote, int canaux, int canal, double i, double j) {
            int i0 = (int) i, j0 = (int) j, p = (j0 * cote + i0) * canaux + canal;
            double fi = i - i0, fj = j - j0;
            return (1 - fj) * ((1 - fi) * v[p] + fi * v[p + canaux]) + fj * ((1 - fi) * v[p + cote * canaux] + fi * v[p + (cote + 1) * canaux]);
        }

        // ---- Copie ----

        /** Écart de couleur à ajouter à la copie : celui du pourtour, étalé régulièrement vers l'intérieur. */
        private float[] raccord(Lecteur dessous, Lecteur origine, double[] deplacement) {
            float[] v = new float[3 * GROSSE * GROSSE], lisse = v.clone();
            boolean[] fixe = new boolean[GROSSE * GROSSE];
            bord.parallelStream().forEach(c -> {
                double[] p = {position(c % GROSSE, GROSSE), position(c / GROSSE, GROSSE)}, d = direction(p[0], p[1]), e = Rotation.appliquer(deplacement, avant(p));
                double[] a = moyenne(dessous, d), b = recouvert(e) ? null : moyenne(origine, e);
                if (a == null || b == null) return;
                fixe[c] = true;
                for (int k = 0; k < 3; k++) v[3 * c + k] = (float) (a[k] - b[k]);
            });
            double[] moyenne = new double[3];
            int n = 0;
            for (int c : bord) {
                if (!fixe[c]) continue;
                n++;
                float[] s = new float[3];
                int voisins = 0;
                for (int j = Math.max(0, c / GROSSE - 3); j <= Math.min(GROSSE - 1, c / GROSSE + 3); j++)
                    for (int i = Math.max(0, c % GROSSE - 3); i <= Math.min(GROSSE - 1, c % GROSSE + 3); i++) {
                        int p = j * GROSSE + i;
                        if (!fixe[p]) continue;
                        voisins++;
                        for (int k = 0; k < 3; k++) s[k] += v[3 * p + k];
                    }
                for (int k = 0; k < 3; k++) {
                    lisse[3 * c + k] = s[k] / voisins;         // le grain de l'image ne doit pas se propager
                    moyenne[k] += lisse[3 * c + k];
                }
            }
            if (n == 0) return lisse;
            for (int c = 0; c < fixe.length; c++) if (!fixe[c]) for (int k = 0; k < 3; k++) lisse[3 * c + k] = (float) (moyenne[k] / n);
            for (int tour = 0; tour < 400; tour++)
                for (int c = 0; c < fixe.length; c++) {
                    if (fixe[c]) continue;
                    int i = c % GROSSE, j = c / GROSSE;
                    int g = i > 0 ? c - 1 : c + 1, d = i < GROSSE - 1 ? c + 1 : c - 1, h = j > 0 ? c - GROSSE : c + GROSSE, b = j < GROSSE - 1 ? c + GROSSE : c - GROSSE;
                    for (int k = 0; k < 3; k++) {
                        float voulu = (lisse[3 * g + k] + lisse[3 * d + k] + lisse[3 * h + k] + lisse[3 * b + k]) / 4;
                        lisse[3 * c + k] += 1.8f * (voulu - lisse[3 * c + k]);
                    }
                }
            return lisse;
        }

        private record Morceau(int y, float[] opacite, float[] raccord, Mat copie, Mat presence) {
        }

        /** Directions de l'image de sortie où la copie est prise. */
        List<double[]> origine(double[] rotation, double[] deplacement) {
            double[] source = Rotation.produit(rotation, deplacement);
            List<double[]> d = new ArrayList<>();
            for (int k = 0; k < 17 * 17; k++)
                d.add(Rotation.appliquer(source, avant(new double[]{etendue * (k % 17 / 8.0 - 1), etendue * (k / 17 / 8.0 - 1)})));
            return d;
        }

        /**
         * @param dessous lit {@code rendu}
         * @param source  partie du rendu où la copie est prise, que lit {@code copie}
         * @param touches reçoit 255 là où un pixel a changé ; null si cela n'intéresse personne
         */
        void recouvrir(RenduSpherique.Resultat rendu, Lecteur dessous, RenduSpherique.Resultat source, Lecteur origine, double[] rotation, double[] deplacement, Mat touches) {
            float[] raccord = raccord(dessous, origine, deplacement);
            Fenetre f = rendu.place(), q = source.place();
            int l = f.l(), h = f.hauteur();
            double[] c = Rotation.appliquer(rotation, centre), inverse = Rotation.transposee(rotation), versSource = Rotation.produit(rotation, deplacement);
            double angle = Math.atan(etendue * Math.sqrt(2)), limite = Math.cos(angle), lat = Math.asin(Math.clamp(c[1], -1, 1));
            int haut = Math.max(f.y(), (int) ((Math.max(-Math.PI / 2, lat - angle) / Math.PI + 0.5) * h) - 1);
            int bas = Math.min(f.y() + f.h(), (int) ((Math.min(Math.PI / 2, lat + angle) / Math.PI + 0.5) * h) + 2);
            try (PointerScope memoire = new PointerScope()) {
                // Tout lire avant d'écrire : l'endroit copié peut toucher la zone à recouvrir.
                List<Morceau> morceaux = new ArrayList<>();
                for (int debut = haut; debut < bas; debut += TRANCHE) {
                    int premiere = debut, lignes = Math.min(TRANCHE, bas - debut);
                    Mat mx = new Mat(lignes, l, CV_32F), my = new Mat(lignes, l, CV_32F), copie = new Mat(), presence = new Mat();
                    FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
                    float[] a = new float[lignes * l], ecart = new float[3 * lignes * l];
                    boolean utile = IntStream.range(0, lignes).parallel().map(j -> {
                        float[] vx = new float[l], vy = new float[l];
                        double phi = ((premiere + j + 0.5) / h - 0.5) * Math.PI, cos = Math.cos(phi), sin = Math.sin(phi);
                        int trouves = 0;
                        for (int i = 0; i < l; i++) {
                            double lon = ((f.x() + i + 0.5) / f.largeur() - 0.5) * 2 * Math.PI;
                            double[] d = {cos * Math.sin(lon), sin, cos * Math.cos(lon)};
                            if (Rotation.scalaire(c, d) < limite) continue;
                            double[] base = Rotation.appliquer(inverse, d), p = aPlat(base);
                            float o = opacite(p[0], p[1]);
                            if (o <= 0) continue;
                            trouves++;
                            a[j * l + i] = o;
                            double gi = (p[0] / etendue + 1) / 2 * (GROSSE - 1), gj = (p[1] / etendue + 1) / 2 * (GROSSE - 1);
                            for (int k = 0; k < 3; k++) ecart[3 * (j * l + i) + k] = (float) entre(raccord, GROSSE, 3, k, gi, gj);
                            double[] s = Rotation.appliquer(versSource, avant(p));
                            vx[i] = (float) q.colonne((Math.atan2(s[0], s[2]) / (2 * Math.PI) + 0.5) * q.largeur() - 0.5);
                            vy[i] = (float) ((Math.atan2(s[1], Math.hypot(s[0], s[2])) / Math.PI + 0.5) * q.hauteur() - 0.5 - q.y());
                            if (q.tour()) vy[i] = Math.clamp(vy[i], 1, q.h() - 3);
                        }
                        bx.put(j * l, vx);
                        by.put(j * l, vy);
                        return trouves;
                    }).sum() > 0;
                    if (!utile) continue;
                    remap(source.image(), copie, mx, my, INTER_CUBIC, q.tour() ? BORDER_WRAP : BORDER_REPLICATE, Scalar.BLACK);
                    remap(source.masque(), presence, mx, my, INTER_NEAREST, q.tour() ? BORDER_WRAP : BORDER_CONSTANT, Scalar.BLACK);
                    morceaux.add(new Morceau(premiere - f.y(), a, ecart, copie, presence));
                }
                for (Morceau m : morceaux) ecrire(m, rendu, l, touches);
            }
        }

        private static void ecrire(Morceau m, RenduSpherique.Resultat rendu, int l, Mat touches) {
            boolean profond = rendu.image().depth() == CV_16U;
            ByteBuffer present = rendu.masque().createBuffer(), copiable = m.presence.createBuffer(), change = touches == null ? null : touches.createBuffer();
            ByteBuffer dessous8 = profond ? null : rendu.image().createBuffer(), dessus8 = profond ? null : m.copie.createBuffer();
            ShortBuffer dessous16 = profond ? rendu.image().createBuffer() : null, dessus16 = profond ? m.copie.createBuffer() : null;
            IntStream.range(0, m.opacite.length).parallel().forEach(i -> {
                if (m.opacite[i] <= 0 || copiable.get(i) == 0) return;
                int p = m.y * l + i;
                float a = present.get(p) == 0 ? 1 : m.opacite[i];        // rien dessous : ne pas fondre avec du noir
                for (int k = 0; k < 3; k++) {
                    int s = 3 * p + k, t = 3 * i + k;
                    if (profond) dessous16.put(s, (short) Math.round((dessous16.get(s) & 0xFFFF) * (1 - a)
                            + Math.clamp((dessus16.get(t) & 0xFFFF) + 257 * m.raccord[t], 0f, 65535f) * a));
                    else dessous8.put(s, (byte) Math.round((dessous8.get(s) & 0xFF) * (1 - a)
                            + Math.clamp((dessus8.get(t) & 0xFF) + m.raccord[t], 0f, 255f) * a));
                }
                present.put(p, (byte) 255);
                if (change != null) change.put(p, (byte) 255);
            });
        }
    }
}
