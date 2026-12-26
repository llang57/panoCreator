package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.opencv_features2d.BFMatcher;
import org.bytedeco.opencv.opencv_features2d.SIFT;

import java.util.*;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Retrouve l'orientation de chaque photo prise en pivotant sur place, ainsi que l'objectif.
 * Étapes : points SIFT, focale par balayage, rotation de chaque paire (RANSAC),
 * placement photo par photo, puis ajustement global (Levenberg-Marquardt).
 */
class AlignementSpherique {

    /**
     * @param rotations matrice appareil → monde de chaque photo, null si elle n'a pas pu être placée
     * @param erreur    erreur typique de raccord, en fraction du grand côté de la photo
     * @param ecarts    écart de chaque point manuel, dans la même unité ; NaN si une photo n'est pas placée
     */
    record Resultat(Objectif objectif, double[][] rotations, double erreur, double[] ecarts) {
        Set<Integer> utilisees() {
            Set<Integer> s = new TreeSet<>();
            for (int i = 0; i < rotations.length; i++) if (rotations[i] != null) s.add(i);
            return s;
        }
    }

    /** Détail désigné par l'utilisateur sur les photos i et j ; {@code couple} contient {u1, v1, u2, v2}. */
    record Manuel(int i, int j, double[] couple) {
    }

    /** Ressemblances trouvées entre les photos : la partie longue du calcul, indépendante des points manuels. */
    static final class Detection {
        private final int nombre;
        private final double cercle;
        private final List<Paire> paires;

        private Detection(int nombre, double cercle, List<Paire> paires) {
            this.nombre = nombre;
            this.cercle = cercle;
            this.paires = paires;
        }
    }

    static final double ERREUR_SUSPECTE = 0.01;
    private static final double POIDS_MANUEL = 5;      // un clic vaut plusieurs points automatiques
    private static final int POINTS_MAX = 3000;
    private static final int COUPLES_MAX = 150;        // par paire, pour l'ajustement
    private static final double SEUIL_LARGE = 0.006;   // distorsion encore inconnue
    private static final double SEUIL_FIN = 0.0025;
    private static final int COUPLES_MIN = 12;

    private final boolean carteGraphique;

    /** @param carteGraphique compare les photos sur la carte graphique ; repli automatique sur le processeur */
    AlignementSpherique(boolean carteGraphique) {
        this.carteGraphique = carteGraphique;
    }

    /** Points communs à deux photos : lignes {u1, v1, u2, v2}. */
    private record Paire(int i, int j, double[][] couples) {
    }

    /** Paire validée ; {@code relative} amène le repère de j dans celui de i. */
    private record Lien(int i, int j, double[][] couples, double[] relative) {
    }

    private record Rotations(double[] relative, int valides) {
    }

    Detection detecter(List<Mat> photos, Suivi suivi) throws StitchException {
        if (photos.size() < 2) throw new StitchException("Il faut au moins deux photos.");
        double cercle = mesurerCercle(photos);
        return new Detection(photos.size(), cercle, apparier(photos, cercle, suivi));
    }

    Resultat aligner(Detection detection, List<Manuel> manuels, Suivi suivi) throws StitchException {
        List<Paire> paires = detection.paires;
        int nombre = detection.nombre;
        if (paires.isEmpty()) throw sansChevauchement();

        suivi.etape("Estimation de l'objectif…", 0.5);
        Objectif objectif = chercherObjectif(paires, detection.cercle);

        suivi.etape("Placement des photos…", 0.6);
        List<Lien> liens = valider(paires, objectif, SEUIL_LARGE);
        if (liens.isEmpty()) throw sansChevauchement();
        Ajustement a = placer(nombre, liens, manuels, objectif, suivi);

        // Second passage : l'objectif étant mieux connu, on retrie toutes les paires plus sévèrement.
        suivi.etape("Ajustement global…", 0.85);
        List<Lien> fins = valider(paires, a.objectif, SEUIL_FIN);
        if (!fins.isEmpty()) {
            Ajustement b = placer(nombre, fins, manuels, a.objectif, suivi);
            if (b.nombre() >= a.nombre()) a = b;
        }
        a.optimiser(60, 0.0006, 3);
        double erreur = a.erreurMediane();
        Ajustement fin = a;
        double[] ecarts = manuels.stream().mapToDouble(m -> fin.rotations[m.i] == null || fin.rotations[m.j] == null
                ? Double.NaN : fin.ecart(m)).toArray();
        redresser(a.rotations);
        return new Resultat(a.objectif, a.rotations, erreur, ecarts);
    }

    private static StitchException sansChevauchement() {
        return new StitchException(
                "Ces photos ne semblent pas se chevaucher. Vérifiez qu'elles montrent une zone commune.");
    }

    // ---- Points communs ----

    private List<Paire> apparier(List<Mat> photos, double cercle, Suivi suivi) {
        int n = photos.size();
        double[][][] points = new double[n][][];
        try (PointerScope memoire = new PointerScope()) {
            Mat[] descripteurs = new Mat[n];
            for (int i = 0; i < n; i++) {
                suivi.etape("Recherche de détails, photo " + (i + 1) + " sur " + n + "…", 0.3 * i / n);
                Mat photo = photos.get(i), d = new Mat();
                KeyPointVector cles = new KeyPointVector();
                // Le bord d'un disque image est identique sur toutes les photos : il tromperait la comparaison.
                Mat zone = new Mat();
                if (cercle < Objectif.SANS_CERCLE) {
                    zone = new Mat(photo.size(), CV_8U, Scalar.BLACK);
                    circle(zone, new Point(photo.cols() / 2, photo.rows() / 2),
                            (int) (0.97 * cercle * Math.max(photo.cols(), photo.rows())), Scalar.WHITE, FILLED, LINE_8, 0);
                }
                SIFT.create(POINTS_MAX, 3, 0.02, 10, 1.6, CV_8U).detectAndCompute(photo, zone, cles, d);
                double cote = Math.max(photo.cols(), photo.rows());
                points[i] = new double[(int) cles.size()][];
                for (int k = 0; k < points[i].length; k++) {
                    Point2f p = cles.get(k).pt();
                    points[i][k] = new double[]{(p.x() + 0.5 - photo.cols() / 2.0) / cote,
                            (p.y() + 0.5 - photo.rows() / 2.0) / cote};
                }
                descripteurs[i] = d;
            }
            List<int[]> combinaisons = new ArrayList<>();
            for (int i = 0; i < n; i++)
                for (int j = i + 1; j < n; j++)
                    if (points[i].length > 1 && points[j].length > 1) combinaisons.add(new int[]{i, j});

            List<Paire> paires = null;
            if (carteGraphique) {
                try {
                    paires = comparerSurCarte(combinaisons, points, descripteurs, suivi);
                } catch (RuntimeException e) {
                    if (e instanceof CancellationException) throw e;
                    System.err.println("Carte graphique inutilisable, calcul sur le processeur : " + e.getMessage());
                }
            }
            if (paires == null) paires = comparerSurProcesseur(combinaisons, points, descripteurs, suivi);
            paires.removeIf(p -> p.couples.length < COUPLES_MIN);
            paires.sort(Comparator.comparingInt((Paire p) -> -p.couples.length)
                    .thenComparingInt(Paire::i).thenComparingInt(Paire::j));   // résultat reproductible
            return paires;
        }
    }

    private static List<Paire> comparerSurProcesseur(List<int[]> combinaisons, double[][][] points,
                                                     Mat[] descripteurs, Suivi suivi) {
        List<Paire> paires = new ArrayList<>();
        int lot = 4 * Runtime.getRuntime().availableProcessors();
        for (int debut = 0; debut < combinaisons.size(); debut += lot) {
            suivi.etape("Comparaison des photos…", 0.3 + 0.2 * debut / combinaisons.size());
            paires.addAll(combinaisons.subList(debut, Math.min(combinaisons.size(), debut + lot)).parallelStream()
                    .map(c -> {
                        try (PointerScope memoire = new PointerScope()) {
                            DMatchVectorVector voisins = new DMatchVectorVector();
                            new BFMatcher(NORM_L2, false).knnMatch(descripteurs[c[0]], descripteurs[c[1]], voisins, 2);
                            return trier(c[0], c[1], points, voisins);
                        }
                    }).toList());
        }
        return paires;
    }

    private static List<Paire> comparerSurCarte(List<int[]> combinaisons, double[][][] points,
                                                Mat[] descripteurs, Suivi suivi) {
        UMat[] surCarte = new UMat[descripteurs.length];
        for (int i = 0; i < surCarte.length; i++) {
            if (descripteurs[i].empty()) continue;
            surCarte[i] = new UMat();
            descripteurs[i].convertTo(surCarte[i], CV_32F);     // seul format géré par OpenCL
        }
        List<Paire> paires = new ArrayList<>();
        BFMatcher comparateur = new BFMatcher(NORM_L2, false);
        for (int[] c : combinaisons) {
            suivi.etape("Comparaison des photos (carte graphique)…", 0.3 + 0.2 * paires.size() / combinaisons.size());
            try (PointerScope memoire = new PointerScope()) {
                DMatchVectorVector voisins = new DMatchVectorVector();
                comparateur.knnMatch(surCarte[c[0]], surCarte[c[1]], voisins, 2);
                paires.add(trier(c[0], c[1], points, voisins));
            }
        }
        return paires;
    }

    /** Garde les ressemblances sans ambiguïté (test de Lowe), un seul candidat par point visé. */
    private static Paire trier(int i, int j, double[][][] points, DMatchVectorVector voisins) {
        Map<Integer, DMatch> parCible = new TreeMap<>();
        for (long k = 0; k < voisins.size(); k++) {
            DMatchVector v = voisins.get(k);
            if (v.size() < 2 || v.get(0).distance() >= 0.75f * v.get(1).distance()) continue;
            parCible.merge(v.get(0).trainIdx(), v.get(0), (x, y) -> x.distance() <= y.distance() ? x : y);
        }
        double[][] couples = parCible.values().stream().map(m -> {
            double[] p = points[i][m.queryIdx()], q = points[j][m.trainIdx()];
            return new double[]{p[0], p[1], q[0], q[1]};
        }).toArray(double[][]::new);
        return new Paire(i, j, couples);
    }

    // ---- Focale et rotations de chaque paire ----

    /**
     * Essaie chaque type d'objectif et toute une gamme de focales, puis garde l'hypothèse
     * qui explique le plus de points communs. À égalité, l'objectif classique l'emporte.
     */
    private static Objectif chercherObjectif(List<Paire> paires, double cercle) {
        List<Paire> meilleures = paires.subList(0, Math.min(40, paires.size()));
        List<Objectif> essais = new ArrayList<>();
        ajouterFocales(essais, Objectif.Type.RECTILIGNE, 0.23, 4.8, cercle);      // 130° à 12°
        ajouterFocales(essais, Objectif.Type.EQUISOLIDE, 0.12, 0.6, cercle);
        ajouterFocales(essais, Objectif.Type.EQUIDISTANT, 0.12, 0.6, cercle);
        double[] scores = essais.parallelStream().mapToDouble(o -> meilleures.stream()
                .mapToInt(p -> ransac(p.couples, o, SEUIL_LARGE / 2, 150).valides).sum()
                * (o.type() == Objectif.Type.RECTILIGNE ? 1.03 : 1)).toArray();
        int m = 0;
        for (int k = 1; k < scores.length; k++) if (scores[k] > scores[m]) m = k;
        return essais.get(m);
    }

    private static void ajouterFocales(List<Objectif> essais, Objectif.Type type, double min, double max, double cercle) {
        for (double f = min; f <= max; f *= 1.065) essais.add(new Objectif(type, f, 0, 0, cercle));
    }

    /** Rayon du disque image d'un fisheye circulaire : au-delà, toutes les photos sont noires. */
    private static double mesurerCercle(List<Mat> photos) {
        double coin = 1;
        for (Mat p : photos) coin = Math.min(coin, Math.hypot(p.cols(), p.rows()) / 2 / Math.max(p.cols(), p.rows()));
        double pas = 0.004;
        for (double r = coin - 0.01; r > 0.15; r -= pas) {
            int max = 0;
            for (Mat p : photos) {
                double cote = Math.max(p.cols(), p.rows());
                try (UByteIndexer pixels = p.createIndexer()) {
                    int eclaires = 0;
                    for (int k = 0; k < 180; k++) {
                        int x = (int) (p.cols() / 2.0 + r * cote * Math.cos(k * Math.PI / 90));
                        int y = (int) (p.rows() / 2.0 + r * cote * Math.sin(k * Math.PI / 90));
                        if (x < 0 || y < 0 || x >= p.cols() || y >= p.rows()) continue;
                        if (pixels.get(y, x, 0) + pixels.get(y, x, 1) + pixels.get(y, x, 2) > 60) eclaires++;
                    }
                    max = Math.max(max, eclaires);
                }
            }
            if (max > 4) return r > coin - 0.03 ? Objectif.SANS_CERCLE : r - 2 * pas;
        }
        return Objectif.SANS_CERCLE;
    }

    private static List<Lien> valider(List<Paire> paires, Objectif o, double seuil) {
        return paires.parallelStream().map(p -> {
            Rotations r = ransac(p.couples, o, seuil, 1500);
            if (r.relative == null || r.valides < COUPLES_MIN || r.valides < 8 + 0.2 * p.couples.length) return null;
            double[][] bons = Arrays.stream(p.couples)
                    .filter(c -> ecart(r.relative, o.rayon(c[0], c[1]), o.rayon(c[2], c[3])) * o.focale() < seuil)
                    .toArray(double[][]::new);
            return new Lien(p.i, p.j, bons, r.relative);
        }).filter(Objects::nonNull).toList();
    }

    private static Rotations ransac(double[][] couples, Objectif o, double seuil, int essais) {
        int n = couples.length;
        double[][] a = new double[n][], b = new double[n][];
        for (int k = 0; k < n; k++) {
            a[k] = o.rayon(couples[k][0], couples[k][1]);
            b[k] = o.rayon(couples[k][2], couples[k][3]);
        }
        double limite = seuil / o.focale();
        Random hasard = new Random(n);
        double[] meilleure = null;
        int max = 0;
        for (int e = 0; e < essais; e++) {
            int p = hasard.nextInt(n), q = hasard.nextInt(n);
            // Une rotation conserve l'angle entre deux directions : rejet immédiat sinon.
            if (p == q || Math.abs(distance(a[p], a[q]) - distance(b[p], b[q])) > 2 * limite) continue;
            double[] r = Rotation.depuisDeuxPaires(a[p], a[q], b[p], b[q]);
            if (r == null) continue;
            int valides = 0;
            for (int k = 0; k < n; k++) if (ecart(r, a[k], b[k]) < limite) valides++;
            if (valides > max) {
                max = valides;
                meilleure = r;
            }
        }
        return new Rotations(meilleure, max);
    }

    private static double distance(double[] a, double[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static double ecart(double[] r, double[] a, double[] b) {
        double x = r[0] * b[0] + r[1] * b[1] + r[2] * b[2] - a[0];
        double y = r[3] * b[0] + r[4] * b[1] + r[5] * b[2] - a[1];
        double z = r[6] * b[0] + r[7] * b[1] + r[8] * b[2] - a[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    // ---- Placement progressif ----

    /** Ajoute à chaque tour la photo la mieux reliée, dans l'orientation que ses voisines confirment le plus. */
    private static Ajustement placer(int nombre, List<Lien> liens, List<Manuel> manuels, Objectif objectif, Suivi suivi) {
        Ajustement a = new Ajustement(objectif, new double[nombre][], manuels);
        Lien premier = Collections.max(liens, Comparator.comparingInt(l -> l.couples.length));
        a.rotations[premier.i] = Rotation.identite();
        Set<Integer> refusees = new HashSet<>();

        while (true) {
            int[] soutien = new int[nombre];
            for (Lien l : liens) {
                if (a.rotations[l.i] != null && a.rotations[l.j] == null) soutien[l.j] += l.couples.length;
                if (a.rotations[l.j] != null && a.rotations[l.i] == null) soutien[l.i] += l.couples.length;
            }
            for (int k = 0; k < nombre; k++)
                if (a.rotations[k] == null && depuisManuels(a, k) != null) soutien[k] += 1;
            int choix = -1;
            for (int k = 0; k < nombre; k++)
                if (soutien[k] > 0 && !refusees.contains(k) && (choix < 0 || soutien[k] > soutien[choix])) choix = k;
            if (choix < 0) {
                a.optimiser(20, 0.002, 1);
                a.optimiser(30, 0.002, 3);
                return a;
            }
            suivi.etape("Placement des photos…", 0.6 + 0.2 * a.nombre() / nombre);

            int photo = choix;
            List<Lien> voisins = liens.stream().filter(l -> l.i == photo && a.rotations[l.j] != null
                    || l.j == photo && a.rotations[l.i] != null).toList();
            double[] meilleure = null;
            int max = 0;
            for (Lien l : voisins) {
                a.rotations[photo] = l.j == photo ? Rotation.produit(a.rotations[l.i], l.relative)
                        : Rotation.produit(a.rotations[l.j], Rotation.transposee(l.relative));
                int accord = voisins.stream().mapToInt(v -> a.valides(v, 3 * SEUIL_LARGE)).sum();
                if (accord > max) {
                    max = accord;
                    meilleure = a.rotations[photo];
                }
            }
            double[] designee = depuisManuels(a, photo);        // l'utilisateur a le dernier mot
            if (designee != null) meilleure = designee;
            a.rotations[photo] = meilleure;
            if (meilleure == null) {
                refusees.add(photo);
                continue;
            }
            for (Lien l : voisins)                       // les liens contradictoires sont écartés
                if (a.valides(l, 3 * SEUIL_LARGE) > l.couples.length / 2) a.liens.add(l);
            a.optimiser(6, 0.002, 0);                    // objectif figé : trop peu de photos pour le corriger
        }
    }

    /** Orientation déduite des points manuels reliant la photo à celles déjà placées ; null s'il en manque. */
    private static double[] depuisManuels(Ajustement a, int photo) {
        List<double[]> monde = new ArrayList<>(), locales = new ArrayList<>();
        for (Manuel m : a.manuels) {
            double[] c = m.couple;
            if (m.i == photo && m.j != photo && a.rotations[m.j] != null) {
                locales.add(a.objectif.rayon(c[0], c[1]));
                monde.add(Rotation.appliquer(a.rotations[m.j], a.objectif.rayon(c[2], c[3])));
            } else if (m.j == photo && m.i != photo && a.rotations[m.i] != null) {
                locales.add(a.objectif.rayon(c[2], c[3]));
                monde.add(Rotation.appliquer(a.rotations[m.i], a.objectif.rayon(c[0], c[1])));
            }
        }
        // Chaque couple de points donne une hypothèse : on garde celle qui s'accorde le mieux avec tous.
        double[] meilleure = null;
        double min = Double.MAX_VALUE;
        for (int p = 0; p < monde.size(); p++)
            for (int q = p + 1; q < monde.size(); q++) {
                if (distance(monde.get(p), monde.get(q)) < 0.02) continue;      // trop proches : roulis incertain
                double[] r = Rotation.depuisDeuxPaires(monde.get(p), monde.get(q), locales.get(p), locales.get(q));
                if (r == null) continue;
                double somme = 0;
                for (int k = 0; k < monde.size(); k++) somme += ecart(r, monde.get(k), locales.get(k));
                if (somme < min) {
                    min = somme;
                    meilleure = r;
                }
            }
        return meilleure;
    }

    /** Fait coïncider l'horizon avec l'équateur et place la première photo au centre. */
    private static void redresser(double[][] rotations) {
        double[] m = new double[9], haut = new double[3];
        for (double[] r : rotations) {
            if (r == null) continue;
            // Un photographe tient l'appareil droit : l'axe x des photos est horizontal.
            for (int i = 0; i < 3; i++) {
                haut[i] -= r[3 * i + 1];
                for (int j = 0; j < 3; j++)
                    m[3 * i + j] += r[3 * i] * r[3 * j] - 0.001 * r[3 * i + 1] * r[3 * j + 1];
            }
        }
        double[] vertical = Rotation.plusPetitVecteurPropre(m);
        double signe = Rotation.scalaire(vertical, haut) > 0 ? -1 : 1;
        double[] bas = {signe * vertical[0], signe * vertical[1], signe * vertical[2]};

        double[] devant = null;
        for (double[] r : rotations) {
            if (r == null) continue;
            double[] z = {r[2], r[5], r[8]};
            double c = Rotation.scalaire(z, bas);
            if (Math.abs(c) < 0.9) {
                devant = Rotation.unitaire(new double[]{z[0] - c * bas[0], z[1] - c * bas[1], z[2] - c * bas[2]});
                break;
            }
        }
        if (devant == null) return;                       // uniquement des vues du sol ou du ciel
        double[] droite = Rotation.vectoriel(bas, devant);
        double[] monde = {droite[0], droite[1], droite[2], bas[0], bas[1], bas[2], devant[0], devant[1], devant[2]};
        for (int i = 0; i < rotations.length; i++)
            if (rotations[i] != null) rotations[i] = Rotation.produit(monde, rotations[i]);
    }

    // ---- Ajustement global ----

    /** Inconnues : trois angles par photo, puis focale, k1 et k2 communs. */
    static final class Ajustement {
        private static final double PAS = 1e-5;
        private static final double PRECISION = 0.0005;    // erreur de mesure attendue, pour doser l'a priori

        private Objectif objectif;
        private final double[][] rotations;
        private final List<Lien> liens = new ArrayList<>();
        private final List<Manuel> manuels;

        private Ajustement(Objectif objectif, double[][] rotations, List<Manuel> manuels) {
            this.manuels = manuels;
            this.objectif = objectif;
            this.rotations = rotations;
        }

        double ecart(Manuel m) {
            return norme(residu(m.i, m.j, m.couple, objectif, rotations));
        }

        /** Points manuels dont les deux photos sont placées. */
        private List<Manuel> manuelsActifs() {
            return manuels.stream().filter(m -> rotations[m.i] != null && rotations[m.j] != null).toList();
        }

        int nombre() {
            return (int) Arrays.stream(rotations).filter(Objects::nonNull).count();
        }

        int valides(Lien l, double seuil) {
            int n = 0;
            for (double[] c : l.couples) if (norme(residu(l, c, objectif, rotations)) < seuil) n++;
            return n;
        }

        double erreurMediane() {
            double[] e = liens.stream().flatMap(l -> Arrays.stream(l.couples)
                    .map(c -> norme(residu(l, c, objectif, rotations)))).mapToDouble(x -> x).sorted().toArray();
            return e.length == 0 ? 0 : e[e.length / 2];
        }

        /** Écart entre les deux directions d'un même détail, ramené en distance sur la photo. */
        private static double[] residu(Lien l, double[] c, Objectif o, double[][] r) {
            return residu(l.i, l.j, c, o, r);
        }

        private static double[] residu(int i, int j, double[] c, Objectif o, double[][] r) {
            double[] a = Rotation.appliquer(r[i], o.rayon(c[0], c[1]));
            double[] b = Rotation.appliquer(r[j], o.rayon(c[2], c[3]));
            return new double[]{o.focale() * (a[0] - b[0]), o.focale() * (a[1] - b[1]), o.focale() * (a[2] - b[2])};
        }

        private static double norme(double[] v) {
            return Math.sqrt(Rotation.scalaire(v, v));
        }

        private double cout(Objectif o, double[][] r, double huber) {
            double choisis = 0;
            for (Manuel m : manuelsActifs()) {
                double e = norme(residu(m.i, m.j, m.couple, o, r));
                choisis += POIDS_MANUEL * (e <= ERREUR_SUSPECTE ? e * e : ERREUR_SUSPECTE * (2 * e - ERREUR_SUSPECTE));
            }
            return choisis + liens.parallelStream().mapToDouble(l -> {
                double s = 0;
                int pas = pas(l);
                for (int k = 0; k < l.couples.length; k += pas) {
                    double e = norme(residu(l, l.couples[k], o, r));
                    s += e <= huber ? e * e : huber * (2 * e - huber);
                }
                return s;
            }).sum() + PRECISION * PRECISION * (o.k1() * o.k1() + o.k2() * o.k2()) / 0.01;
        }

        private static int pas(Lien l) {
            return Math.max(1, l.couples.length / COUPLES_MAX);
        }

        /** @param libres nombre de paramètres d'objectif ajustés : 0 aucun, 1 focale, 3 focale et distorsion */
        void optimiser(int tours, double huber, int libres) {
            int[] colonne = new int[rotations.length];
            int n = 0;
            for (int i = 0; i < colonne.length; i++) colonne[i] = rotations[i] == null ? -1 : 3 * n++;
            int taille = 3 * n + 3;
            double amorti = 1e-4, cout = cout(objectif, rotations, huber);

            for (int tour = 0; tour < tours; tour++) {
                double[][] h = new double[taille][taille];
                double[] g = new double[taille];
                for (Lien l : liens)
                    for (int k = 0; k < l.couples.length; k += pas(l))
                        accumuler(l.i, l.j, l.couples[k], 1, colonne, taille, huber, h, g);
                for (Manuel m : manuelsActifs())
                    accumuler(m.i, m.j, m.couple, POIDS_MANUEL, colonne, taille, ERREUR_SUSPECTE, h, g);
                double a = PRECISION * PRECISION / 0.01;
                h[taille - 2][taille - 2] += a;
                h[taille - 1][taille - 1] += a;
                g[taille - 2] += a * objectif.k1();
                g[taille - 1] += a * objectif.k2();

                for (int p = taille - 3 + libres; p < taille; p++) {      // paramètres figés
                    for (int q = 0; q < taille; q++) h[p][q] = h[q][p] = 0;
                    h[p][p] = 1;
                    g[p] = 0;
                }

                boolean progres = false;
                double gain = 0;
                for (int essai = 0; essai < 8 && !progres; essai++) {
                    double[] d = resoudre(h, g, amorti);
                    Objectif o = objectif.avec(objectif.focale() - d[taille - 3],
                            objectif.k1() - d[taille - 2], objectif.k2() - d[taille - 1]);
                    double[][] r = new double[rotations.length][];
                    for (int i = 0; i < r.length; i++)
                        if (colonne[i] >= 0) r[i] = Rotation.produit(Rotation.exponentielle(
                                -d[colonne[i]], -d[colonne[i] + 1], -d[colonne[i] + 2]), rotations[i]);
                    double nouveau = o.focale() > 0.1 && o.focale() < 20 ? cout(o, r, huber) : Double.MAX_VALUE;
                    if (nouveau < cout) {
                        gain = (cout - nouveau) / cout;
                        cout = nouveau;
                        objectif = o;
                        System.arraycopy(r, 0, rotations, 0, r.length);
                        amorti = Math.max(1e-9, amorti / 5);
                        progres = true;
                    } else amorti *= 8;
                }
                if (!progres || gain < 1e-7) return;
            }
        }

        private void accumuler(int i, int k, double[] c, double importance, int[] colonne, int taille,
                               double huber, double[][] h, double[] g) {
            Objectif o = objectif;
            double f = o.focale();
            int ci = colonne[i], ck = colonne[k], co = taille - 3;
            int[] col = {ci, ci + 1, ci + 2, ck, ck + 1, ck + 2, co, co + 1, co + 2};
            double[] e = residu(i, k, c, o, rotations);
            double[] a = Rotation.appliquer(rotations[i], o.rayon(c[0], c[1]));
            double[] b = Rotation.appliquer(rotations[k], o.rayon(c[2], c[3]));
            double n = norme(e), poids = importance * (n <= huber ? 1 : huber / n);
            double[][] j = {{0, -f * a[2], f * a[1]}, {f * a[2], 0, -f * a[0]}, {-f * a[1], f * a[0], 0},   // dérivée de w × a
                    {0, f * b[2], -f * b[1]}, {-f * b[2], 0, f * b[0]}, {f * b[1], -f * b[0], 0},
                    derivee(i, k, c, e, o.avec(f + PAS, o.k1(), o.k2())),
                    derivee(i, k, c, e, o.avec(f, o.k1() + PAS, o.k2())),
                    derivee(i, k, c, e, o.avec(f, o.k1(), o.k2() + PAS))};
            for (int p = 0; p < 9; p++) {
                g[col[p]] += poids * Rotation.scalaire(j[p], e);
                for (int q = 0; q < 9; q++) h[col[p]][col[q]] += poids * Rotation.scalaire(j[p], j[q]);
            }
        }

        private double[] derivee(int i, int k, double[] c, double[] e, Objectif voisin) {
            double[] v = residu(i, k, c, voisin, rotations);
            return new double[]{(v[0] - e[0]) / PAS, (v[1] - e[1]) / PAS, (v[2] - e[2]) / PAS};
        }

        /** Résout (H + amortissement) d = g par factorisation de Cholesky. */
        static double[] resoudre(double[][] h, double[] g, double amorti) {
            int n = g.length;
            double[][] c = new double[n][n];
            for (int i = 0; i < n; i++)
                for (int j = 0; j <= i; j++) {
                    double s = i == j ? h[i][i] * (1 + amorti) + 1e-9 : h[i][j];
                    for (int k = 0; k < j; k++) s -= c[i][k] * c[j][k];
                    c[i][j] = i == j ? Math.sqrt(Math.max(s, 1e-12)) : s / c[j][j];
                }
            double[] x = g.clone();
            for (int i = 0; i < n; i++) {
                for (int k = 0; k < i; k++) x[i] -= c[i][k] * x[k];
                x[i] /= c[i][i];
            }
            for (int i = n - 1; i >= 0; i--) {
                for (int k = i + 1; k < n; k++) x[i] -= c[k][i] * x[k];
                x[i] /= c[i][i];
            }
            return x;
        }
    }
}
