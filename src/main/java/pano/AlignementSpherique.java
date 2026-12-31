package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.opencv_features2d.BFMatcher;
import org.bytedeco.opencv.opencv_features2d.SIFT;

import java.util.*;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Retrouve l'orientation de chaque photo prise en pivotant sur place, ainsi que l'objectif.
 * Étapes : points SIFT, focale par balayage, rotation de chaque paire (RANSAC),
 * placement photo par photo, puis ajustement global (Levenberg-Marquardt).
 */
class AlignementSpherique {

    /**
     * @param objectifs un objectif par groupe de photos
     * @param groupes   groupe de chaque photo
     * @param rotations matrice appareil → monde de chaque photo, null si elle n'a pas pu être placée
     * @param erreur    erreur typique de raccord, en fraction du grand côté de la photo
     * @param ecarts    écart de chaque point manuel, dans la même unité ; NaN si une photo n'est pas placée
     * @param communs   points trouvés automatiquement et retenus pour le calage
     * @param reprises  photos sans raccord, placées comme dans un autre projet ou d'après la grille
     * @param grille    disposition régulière des photos ; null si aucune n'est reconnue
     */
    record Resultat(Objectif[] objectifs, int[] groupes, double[][] rotations, double erreur, double[] ecarts,
                    List<Commun> communs, Set<Integer> reprises, Grille grille) {

        /** Sans photo ajoutée après coup. */
        Resultat(Objectif[] objectifs, int[] groupes, double[][] rotations, double erreur, double[] ecarts, List<Commun> communs) {
            this(objectifs, groupes, rotations, erreur, ecarts, communs, Set.of(), null);
        }

        /** Objectif de la photo i. */
        Objectif objectif(int i) {
            return objectifs[groupes[i]];
        }

        /** Même calage, avec d'autres rotations. */
        Resultat avec(double[][] nouvelles) {
            return new Resultat(objectifs, groupes, nouvelles, erreur, ecarts, communs, reprises, grille);
        }

        /** Même calage, complété par des photos que rien ne raccordait. */
        Resultat avecReprises(double[][] nouvelles, Set<Integer> placees) {
            return new Resultat(objectifs, groupes, nouvelles, erreur, ecarts, communs, placees, grille);
        }

        /** Même calage, dont la disposition est reconnue. */
        Resultat avec(Grille reconnue) {
            return new Resultat(objectifs, groupes, rotations, erreur, ecarts, communs, reprises, reconnue);
        }

        /** Objectifs des photos placées. */
        List<Objectif> optiques() {
            return utilisees().stream().map(i -> groupes[i]).distinct().map(g -> objectifs[g]).toList();
        }

        /** Rangs des photos placées, dans l'ordre. */
        Set<Integer> utilisees() {
            Set<Integer> s = new TreeSet<>();
            for (int i = 0; i < rotations.length; i++) if (rotations[i] != null) s.add(i);
            return s;
        }
    }

    /** Détail reconnu sur les photos i et j ; {@code couple} contient {u1, v1, u2, v2}, l'écart est une fraction du grand côté. */
    record Commun(int i, int j, double[] couple, double ecart) {
    }

    /** Détail désigné par l'utilisateur sur les photos i et j ; {@code couple} contient {u1, v1, u2, v2}. */
    record Manuel(int i, int j, double[] couple) {
    }

    /** Ressemblances trouvées entre les photos : la partie longue du calcul, indépendante des points manuels. */
    static final class Detection {
        private final int[] groupes;
        private final Objectif[] gabarits;        // disque image de chaque groupe, optique encore inconnue
        private final List<Paire> paires;
        private final List<Paire> repetitions;    // autres expositions d'une vue, reliées à la principale
        /** Nombre de détails trouvés sur chaque photo. */
        final int[] details;

        private Detection(int[] groupes, Objectif[] gabarits, List<Paire> paires, List<Paire> repetitions, int[] details) {
            this.details = details;
            this.groupes = groupes;
            this.gabarits = gabarits;
            this.paires = paires;
            this.repetitions = repetitions;
        }

        /** Calage des mêmes photos comme si elles montraient une surface plate ; null s'il échoue. */
        MosaiquePlate.Calage aPlat() {
            return MosaiquePlate.caler(groupes.length, paires.stream().map(Paire::couples).toList(),
                    paires.stream().map(p -> new int[]{p.i, p.j}).toList());
        }

        /** Les mêmes ressemblances, sans celles que l'utilisateur a supprimées. */
        Detection sans(List<Manuel> ecartes) {
            if (ecartes.isEmpty()) return this;
            Map<List<Integer>, List<double[]>> parPaire = new HashMap<>();
            for (Manuel m : ecartes) {
                double[] c = m.couple;
                parPaire.computeIfAbsent(List.of(m.i, m.j), k -> new ArrayList<>()).add(c);
                parPaire.computeIfAbsent(List.of(m.j, m.i), k -> new ArrayList<>()).add(new double[]{c[2], c[3], c[0], c[1]});
            }
            return new Detection(groupes, gabarits, filtrer(paires, parPaire), filtrer(repetitions, parPaire), details);
        }

        private static List<Paire> filtrer(List<Paire> paires, Map<List<Integer>, List<double[]>> ecartes) {
            return paires.stream().map(p -> {
                List<double[]> e = ecartes.get(List.of(p.i, p.j));
                return e == null ? p : new Paire(p.i, p.j, Arrays.stream(p.couples).filter(c -> e.stream().noneMatch(x -> {
                    for (int k = 0; k < 4; k++) if (Math.abs(x[k] - c[k]) >= PointControle.TOLERANCE) return false;
                    return true;
                })).toArray(double[][]::new));
            }).filter(p -> p.couples.length >= COUPLES_MIN).sorted(PLUS_SURES).toList();
        }
    }

    /** Déplacement médian, sur la photo, en dessous duquel deux photos montrent la même vue. */
    private static final double IMMOBILE = 0.06;
    static final double ERREUR_SUSPECTE = 0.01;
    private static final double POIDS_MANUEL = 5;      // un clic vaut plusieurs points automatiques
    private static final int POINTS_MAX = 3000;
    private static final int COUPLES_MAX = 150;        // par paire, pour l'ajustement
    private static final int POINTS_AJUSTES = 40_000;  // en tout
    private static final double SEUIL_LARGE = 0.006;   // distorsion encore inconnue
    private static final double SEUIL_FIN = 0.0025;
    private static final int COUPLES_MIN = 12;
    /** Au-delà, comparer finement toutes les photos entre elles et réajuster après chacune serait trop long. */
    private static final int GRANDE_SERIE = 40;
    /** Par photo d'une grande série : détails de la comparaison rapide, et photos comparées ensuite finement. */
    private static final int DETAILS_RAPIDES = 300, VOISINES = 12;
    /** Avantage donné à l'objectif annoncé par l'EXIF : départage les cas douteux sans masquer une erreur nette. */
    private static final double BONUS_INDICE = 1.15;

    private final boolean carteGraphique;

    /** @param carteGraphique compare les photos sur la carte graphique ; repli automatique sur le processeur */
    AlignementSpherique(boolean carteGraphique) {
        this.carteGraphique = carteGraphique;
    }

    /** Points communs à deux photos : lignes {u1, v1, u2, v2}. */
    private record Paire(int i, int j, double[][] couples) {
    }

    private static final Comparator<Paire> PLUS_SURES = Comparator.comparingInt((Paire p) -> -p.couples.length)
            .thenComparingInt(Paire::i).thenComparingInt(Paire::j);             // résultat reproductible

    /** Paire validée ; {@code relative} amène le repère de j dans celui de i. */
    private record Lien(int i, int j, double[][] couples, double[] relative) {
    }

    private record Rotations(double[] relative, int valides) {
    }

    /**
     * @param groupes numéro d'objectif de chaque photo, à partir de 0
     * @param serie   pour ne comparer que les photos voisines dans la grille indiquée ; null sans grille
     */
    Detection detecter(List<Mat> photos, int[] groupes, Grille.Serie serie, Suivi suivi) throws StitchException {
        if (photos.size() < 2) throw new StitchException(t("Il faut au moins deux photos."));
        Objectif[] gabarits = new Objectif[Arrays.stream(groupes).max().orElse(0) + 1];
        for (int g = 0; g < gabarits.length; g++) {
            int groupe = g;
            gabarits[g] = mesurerDisque(IntStream.range(0, groupes.length).filter(i -> groupes[i] == groupe)
                    .mapToObj(photos::get).toList());
        }
        return apparier(photos, groupes, gabarits, serie, suivi);
    }

    /** @param connus objectif présumé de chaque groupe ; liste vide si on ne sait rien */
    Resultat aligner(Detection detection, List<IndiceObjectif> connus, List<Manuel> manuels, Suivi suivi) throws StitchException {
        List<Paire> paires = detection.paires;
        int[] groupes = detection.groupes;
        if (paires.isEmpty()) throw sansChevauchement();

        IndiceObjectif[] indices = IntStream.range(0, detection.gabarits.length)
                .mapToObj(g -> g < connus.size() ? connus.get(g) : IndiceObjectif.INCONNU).toArray(IndiceObjectif[]::new);
        suivi.etape(t("Estimation de l'objectif…"), 0.5);
        Objectif[] objectifs = chercherObjectifs(paires, groupes, detection.gabarits, indices);

        suivi.etape(t("Placement des photos…"), 0.6);
        List<Lien> liens = valider(paires, objectifs, groupes, SEUIL_LARGE);
        if (liens.isEmpty()) throw sansChevauchement();
        Ajustement a = placer(liens, manuels, objectifs, groupes, suivi);
        a = secondeChance(a, paires, manuels, detection.gabarits, suivi);
        groupes = a.groupes;

        // Second passage : l'objectif étant mieux connu, on retrie toutes les paires plus sévèrement.
        suivi.etape(t("Ajustement global…"), 0.85);
        List<Lien> fins = valider(paires, a.objectifs, groupes, SEUIL_FIN);
        if (!fins.isEmpty()) {
            Ajustement b = placer(fins, manuels, a.objectifs.clone(), groupes, suivi);
            if (b.nombre() >= a.nombre()) a = b;
        }
        for (Paire p : detection.repetitions) groupes[p.j] = groupes[p.i];
        for (Lien l : valider(detection.repetitions, a.objectifs, groupes, SEUIL_FIN)) {
            if (a.rotations[l.i] == null) continue;
            if (a.rotations[l.j] == null) a.rotations[l.j] = Rotation.produit(a.rotations[l.i], l.relative);
            a.liens.add(l);
        }
        a.optimiser(60, 0.0006, Ajustement.TOUT);
        double erreur = a.erreurMediane();
        Ajustement fin = a;
        double[] ecarts = manuels.stream().mapToDouble(m -> fin.rotations[m.i] == null || fin.rotations[m.j] == null
                ? Double.NaN : fin.ecart(m)).toArray();
        redresser(a.rotations);
        return new Resultat(a.objectifs, groupes, a.rotations, erreur, ecarts, a.communs());
    }

    private static StitchException sansChevauchement() {
        return new StitchException(
                t("Ces photos ne semblent pas se chevaucher. Vérifiez qu'elles montrent une zone commune."));
    }

    // ---- Points communs ----

    private Detection apparier(List<Mat> photos, int[] groupes, Objectif[] gabarits, Grille.Serie serie, Suivi suivi) {
        int n = photos.size();
        boolean grille = serie != null && serie.indiquee() != null;
        double[][][] points = new double[n][][];
        try (PointerScope memoire = new PointerScope()) {
            Mat[] descripteurs = new Mat[n], rapides = new Mat[n];
            for (int i = 0; i < n; i++) {
                suivi.etape(t("Recherche de détails, photo {0} sur {1}…", (i + 1), n), 0.3 * i / n);
                Mat photo = photos.get(i), d = new Mat();
                KeyPointVector cles = new KeyPointVector();
                // Le bord d'un disque image est identique sur toutes les photos : il tromperait la comparaison.
                Mat zone = new Mat();
                Objectif gabarit = gabarits[groupes[i]];
                double cote = Math.max(photo.cols(), photo.rows());
                if (gabarit.circulaire()) {
                    zone = new Mat(photo.size(), CV_8U, Scalar.BLACK);
                    circle(zone, new Point((int) (photo.cols() / 2.0 + gabarit.dx() * cote),
                                    (int) (photo.rows() / 2.0 + gabarit.dy() * cote)),
                            (int) (0.98 * gabarit.cercle() * cote), Scalar.WHITE, FILLED, LINE_8, 0);
                }
                SIFT.create(POINTS_MAX, 3, 0.02, 10, 1.6, CV_8U).detectAndCompute(photo, zone, cles, d);
                points[i] = new double[(int) cles.size()][];
                for (int k = 0; k < points[i].length; k++) {
                    Point2f p = cles.get(k).pt();
                    points[i][k] = new double[]{(p.x() + 0.5 - photo.cols() / 2.0) / cote,
                            (p.y() + 0.5 - photo.rows() / 2.0) / cote};
                }
                descripteurs[i] = d;
                if (n > GRANDE_SERIE && !grille) rapides[i] = plusNets(cles, d);
            }
            // Une seule exposition par vue sert à relier les vues entre elles.
            List<Paire> repetitions = comparer(FusionExpositions.pressentir(photos, groupes), points, descripteurs, suivi);
            repetitions.removeIf(p -> p.couples.length < COUPLES_MIN || deplacement(p) > IMMOBILE);
            Set<Integer> secondaires = repetitions.stream().map(Paire::j).collect(Collectors.toSet());

            List<int[]> combinaisons = new ArrayList<>();
            for (int i = 0; i < n; i++)
                for (int j = i + 1; j < n; j++)
                    if (!secondaires.contains(i) && !secondaires.contains(j) && (!grille || serie.voisines(i, j))) combinaisons.add(new int[]{i, j});
            List<Paire> paires = n > GRANDE_SERIE && !grille ? comparerParVoisines(combinaisons, points, descripteurs, rapides, suivi)
                    : comparer(combinaisons, points, descripteurs, suivi);
            paires.removeIf(p -> p.couples.length < COUPLES_MIN);
            paires.sort(PLUS_SURES);
            return new Detection(groupes, gabarits, paires, repetitions, Arrays.stream(points).mapToInt(p -> p.length).toArray());
        }
    }

    /** Descripteurs des détails les plus nets. */
    private static Mat plusNets(KeyPointVector cles, Mat descripteurs) {
        int n = (int) cles.size();
        if (n <= DETAILS_RAPIDES) return descripteurs;
        float[] nettete = new float[n];
        for (int k = 0; k < n; k++) nettete[k] = cles.get(k).response();
        int[] rangs = IntStream.range(0, n).boxed().sorted(Comparator.comparingDouble(k -> -nettete[k])).limit(DETAILS_RAPIDES)
                .mapToInt(k -> k).toArray();
        Mat nets = new Mat(rangs.length, descripteurs.cols(), descripteurs.type());
        for (int k = 0; k < rangs.length; k++) descripteurs.row(rangs[k]).copyTo(nets.row(k));
        return nets;
    }

    /**
     * Compare vite toutes les photos d'une grande série, sur leurs détails les plus nets, puis finement chacune avec les plus
     * ressemblantes et ses voisines dans l'ordre de prise de vue. Les groupes de photos restés sans lien entre eux sont enfin comparés en entier.
     */
    private List<Paire> comparerParVoisines(List<int[]> toutes, double[][][] points, Mat[] descripteurs, Mat[] rapides, Suivi suivi) {
        int n = points.length;
        int[] communs = new int[toutes.size()];
        int lot = 2000;
        for (int debut = 0; debut < toutes.size(); debut += lot) {
            suivi.etape(t("Recherche des photos voisines…"), 0.3 + 0.08 * debut / toutes.size());
            IntStream.range(debut, Math.min(toutes.size(), debut + lot)).parallel().forEach(k -> {
                int[] c = toutes.get(k);
                if (rapides[c[0]].rows() < 2 || rapides[c[1]].rows() < 2) return;
                try (PointerScope memoire = new PointerScope()) {
                    DMatchVectorVector voisins = new DMatchVectorVector();
                    new BFMatcher(NORM_L2, false).knnMatch(rapides[c[0]], rapides[c[1]], voisins, 2);
                    communs[k] = trier(c[0], c[1], points, voisins, false).couples.length;
                }
            });
        }
        List<List<Integer>> parPhoto = IntStream.range(0, n).mapToObj(i -> (List<Integer>) new ArrayList<Integer>()).toList();
        for (int k = 0; k < communs.length; k++) for (int photo : toutes.get(k)) parPhoto.get(photo).add(k);
        boolean[] retenue = new boolean[communs.length];
        for (List<Integer> rangs : parPhoto)
            rangs.stream().filter(k -> communs[k] > 2).sorted(Comparator.comparingInt(k -> -communs[k])).limit(VOISINES).forEach(k -> retenue[k] = true);
        for (int k = 0; k < communs.length; k++) retenue[k] |= toutes.get(k)[1] - toutes.get(k)[0] <= 2;
        List<Paire> paires = comparer(IntStream.range(0, communs.length).filter(k -> retenue[k]).mapToObj(toutes::get).toList(), points, descripteurs, suivi);

        int[] ilots = ilots(n, paires);
        List<int[]> restantes = IntStream.range(0, communs.length).filter(k -> !retenue[k] && ilots[toutes.get(k)[0]] != ilots[toutes.get(k)[1]])
                .mapToObj(toutes::get).toList();
        if (!restantes.isEmpty()) paires.addAll(comparer(restantes, points, descripteurs, suivi));
        return paires;
    }

    /** Numéro commun aux photos reliées entre elles, directement ou de proche en proche. */
    private static int[] ilots(int n, List<Paire> paires) {
        int[] ilots = IntStream.range(0, n).toArray();
        for (Paire p : paires) {
            int a = ilots[p.i], b = ilots[p.j];
            if (p.couples.length >= 2 * COUPLES_MIN && a != b)
                for (int k = 0; k < n; k++) if (ilots[k] == b) ilots[k] = a;
        }
        return ilots;
    }

    private List<Paire> comparer(List<int[]> toutes, double[][][] points, Mat[] descripteurs, Suivi suivi) {
        List<int[]> combinaisons = toutes.stream().filter(c -> points[c[0]].length > 1 && points[c[1]].length > 1).toList();
        if (carteGraphique && !combinaisons.isEmpty()) {
            try {
                return comparerSurCarte(combinaisons, points, descripteurs, suivi);
            } catch (RuntimeException e) {
                if (e instanceof CancellationException) throw e;
                System.err.println("Carte graphique inutilisable, calcul sur le processeur : " + e.getMessage());
            }
        }
        return comparerSurProcesseur(combinaisons, points, descripteurs, suivi);
    }

    private static List<Paire> comparerSurProcesseur(List<int[]> combinaisons, double[][][] points,
                                                     Mat[] descripteurs, Suivi suivi) {
        // Bien plus rapide qu'en nombres entiers.
        Mat[] reels = new Mat[descripteurs.length];
        Arrays.setAll(reels, i -> {
            Mat r = new Mat();
            if (!descripteurs[i].empty()) descripteurs[i].convertTo(r, CV_32F);
            return r;
        });
        List<Paire> paires = new ArrayList<>();
        int lot = 4 * Runtime.getRuntime().availableProcessors();
        for (int debut = 0; debut < combinaisons.size(); debut += lot) {
            suivi.etape(t("Comparaison des photos…"), 0.3 + 0.2 * debut / combinaisons.size());
            paires.addAll(combinaisons.subList(debut, Math.min(combinaisons.size(), debut + lot)).parallelStream()
                    .map(c -> {
                        try (PointerScope memoire = new PointerScope()) {
                            DMatchVectorVector voisins = new DMatchVectorVector();
                            new BFMatcher(NORM_L2, false).knnMatch(reels[c[0]], reels[c[1]], voisins, 2);
                            return trier(c[0], c[1], points, voisins, true);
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
            suivi.etape(t("Comparaison des photos (carte graphique)…"), 0.3 + 0.2 * paires.size() / combinaisons.size());
            try (PointerScope memoire = new PointerScope()) {
                DMatchVectorVector voisins = new DMatchVectorVector();
                comparateur.knnMatch(surCarte[c[0]], surCarte[c[1]], voisins, 2);
                paires.add(trier(c[0], c[1], points, voisins, true));
            }
        }
        return paires;
    }

    /**
     * Garde les ressemblances sans ambiguïté (test de Lowe), un seul candidat par point visé.
     *
     * @param placer faux si seul leur nombre compte : les points ne sont alors pas remplis
     */
    private static Paire trier(int i, int j, double[][][] points, DMatchVectorVector voisins, boolean placer) {
        Map<Integer, DMatch> parCible = new TreeMap<>();
        for (long k = 0; k < voisins.size(); k++) {
            DMatchVector v = voisins.get(k);
            if (v.size() < 2 || v.get(0).distance() >= 0.75f * v.get(1).distance()) continue;
            parCible.merge(v.get(0).trainIdx(), v.get(0), (x, y) -> x.distance() <= y.distance() ? x : y);
        }
        if (!placer) return new Paire(i, j, new double[parCible.size()][]);
        double[][] couples = parCible.values().stream().map(m -> {
            double[] p = points[i][m.queryIdx()], q = points[j][m.trainIdx()];
            return new double[]{p[0], p[1], q[0], q[1]};
        }).toArray(double[][]::new);
        return new Paire(i, j, couples);
    }

    // ---- Focale et rotations de chaque paire ----

    /**
     * Détermine l'objectif de chaque groupe : d'abord celui dont les photos se recouvrent le plus,
     * puis les autres de proche en proche. Sans recouvrement interne (caméra à deux objectifs),
     * tous les groupes sont supposés avoir la même optique, à un ajustement près.
     */
    private static Objectif[] chercherObjectifs(List<Paire> paires, int[] groupes, Objectif[] gabarits, IndiceObjectif[] indices) {
        // Deux photos prises dans la même direction se superposent quel que soit l'objectif.
        List<Paire> parlantes = paires.stream().filter(p -> deplacement(p) > IMMOBILE).toList();
        if (!parlantes.isEmpty()) paires = parlantes;
        Objectif[] trouves = new Objectif[gabarits.length];
        List<Paire> retenues = paires;
        int premier = groupeSuivant(paires, groupes, trouves);
        if (premier < 0) {
            Objectif commun = balayer(paires, groupes, gabarits, indices, trouves, -1);
            for (int g = 0; g < trouves.length; g++) trouves[g] = gabarits[g].essayer(commun.type(), commun.focale());
            if (!Arrays.stream(indices).allMatch(IndiceObjectif::focaleConnue)) return trouves;
            // Une photo par objectif, mais toutes les focales sont connues : souvent mieux qu'une optique commune.
            Objectif[] presumes = new Objectif[gabarits.length];
            for (int g = 0; g < presumes.length; g++) presumes[g] = presumer(gabarits[g], indices[g]);
            List<Paire> utiles = paires.subList(0, Math.min(40, paires.size()));
            boolean impose = Arrays.stream(indices).anyMatch(IndiceObjectif::impose);
            return impose || BONUS_INDICE * score(utiles, groupes, presumes) >= score(utiles, groupes, trouves) ? presumes : trouves;
        }
        for (int g = premier; g >= 0; g = groupeSuivant(paires, groupes, trouves)) {
            int groupe = g;
            List<Paire> utiles = retenues.stream().filter(p -> exploitable(p, groupe, groupes, trouves)).toList();
            Objectif o = balayer(utiles, groupes, gabarits, indices, trouves, g);
            trouves[g] = gabarits[g].essayer(o.type(), o.focale());
        }
        for (int g = 0; g < trouves.length; g++)          // photos isolées : même optique, faute de mieux
            if (trouves[g] == null) trouves[g] = indices[g].focaleConnue() ? presumer(gabarits[g], indices[g])
                    : gabarits[g].essayer(trouves[premier].type(), trouves[premier].focale());
        return trouves;
    }

    private static Objectif presumer(Objectif gabarit, IndiceObjectif indice) {
        Objectif.Type type = indice.type() != null ? indice.type()
                : gabarit.circulaire() ? Objectif.Type.EQUISOLIDE : Objectif.Type.RECTILIGNE;
        return gabarit.essayer(type, indice.focale());
    }

    /** Déplacement médian des points communs entre les deux photos. */
    private static double deplacement(Paire p) {
        double[] d = Arrays.stream(p.couples).mapToDouble(c -> Math.hypot(c[0] - c[2], c[1] - c[3])).sorted().toArray();
        return d[d.length / 2];
    }

    /**
     * Photos sans doute mal placées : la plupart des points communs avec leurs voisines les plus
     * ressemblantes ne se superposent pas. Soit elles montrent peu de détails, soit leur objectif est autre.
     */
    private static Set<Integer> douteuses(Ajustement a, List<Paire> paires) {
        Set<Integer> trouvees = new HashSet<>();
        for (int i = 0; i < a.rotations.length; i++) if (a.rotations[i] == null) trouvees.add(i);
        while (a.rotations.length - trouvees.size() > 2) {
            int pire = -1;
            double min = 0.5;
            for (int i = 0; i < a.rotations.length; i++) {
                int photo = i;
                if (trouvees.contains(i)) continue;
                List<Paire> proches = paires.stream().filter(p -> (p.i == photo || p.j == photo)       // déjà triées
                        && !trouvees.contains(p.i) && !trouvees.contains(p.j)).limit(3).toList();
                int total = proches.stream().mapToInt(p -> p.couples.length).sum();
                double accord = total == 0 ? 0 : proches.stream()
                        .mapToInt(p -> a.valides(p, 3 * SEUIL_LARGE)).sum() / (double) total;
                if (accord < min) {
                    min = accord;
                    pire = i;
                }
            }
            if (pire < 0) break;
            trouvees.add(pire);                   // elle ne compte plus dans le jugement de ses voisines
        }
        return trouvees;
    }

    /**
     * Une photo non placée, ou douteuse, a peut-être été prise avec un autre objectif que ses métadonnées
     * ne signalaient pas : on lui en cherche un, gardé seulement s'il fait concorder nettement plus de points.
     */
    private static Ajustement secondeChance(Ajustement a, List<Paire> paires, List<Manuel> manuels,
                                            Objectif[] gabarits, Suivi suivi) {
        Set<Integer> essayees = new HashSet<>();
        for (int tour = 0; tour < 6; tour++) {
            Set<Integer> candidates = douteuses(a, paires);
            int[] soutien = new int[a.groupes.length];
            for (Paire p : paires) {
                if (!candidates.contains(p.i) && candidates.contains(p.j)) soutien[p.j] += p.couples.length;
                if (!candidates.contains(p.j) && candidates.contains(p.i)) soutien[p.i] += p.couples.length;
            }
            int photo = candidates.stream().filter(i -> !essayees.contains(i) && soutien[i] >= 2 * COUPLES_MIN)
                    .max(Comparator.comparingInt(i -> soutien[i])).orElse(-1);
            if (photo < 0) return a;
            essayees.add(photo);
            suivi.etape(t("Recherche d'un autre objectif…"), 0.8);

            int nouveau = a.objectifs.length;
            int[] groupes = a.groupes.clone();
            Objectif[] objectifs = Arrays.copyOf(a.objectifs, nouveau + 1), modeles = Arrays.copyOf(gabarits, nouveau + 1);
            modeles[nouveau] = gabarits[a.groupes[photo]];
            for (int i : candidates) if (a.groupes[i] == a.groupes[photo]) groupes[i] = nouveau;
            List<Paire> utiles = paires.stream().filter(p -> p.i == photo && !candidates.contains(p.j)
                    || p.j == photo && !candidates.contains(p.i)).toList();
            Objectif trouve = balayer(utiles, groupes, modeles, new IndiceObjectif[nouveau + 1], objectifs, nouveau);
            objectifs[nouveau] = modeles[nouveau].essayer(trouve.type(), trouve.focale());
            Ajustement essai = placer(valider(paires, objectifs, groupes, SEUIL_LARGE), manuels, objectifs, groupes, suivi);
            if (essai.nombre() >= a.nombre()
                    && accord(essai, paires, candidates) > 1.2 * accord(a, paires, candidates) + COUPLES_MIN) {
                a = essai;
                gabarits = modeles;
            }
        }
        return a;
    }

    /** Nombre de points communs bien superposés sur les photos indiquées. */
    private static int accord(Ajustement a, List<Paire> paires, Set<Integer> photos) {
        return paires.stream().filter(p -> (photos.contains(p.i) || photos.contains(p.j))
                && a.rotations[p.i] != null && a.rotations[p.j] != null).mapToInt(p -> a.valides(p, SEUIL_LARGE)).sum();
    }

    /** Vrai si la paire renseigne sur le groupe : l'autre photo est du même groupe ou d'un groupe connu. */
    private static boolean exploitable(Paire p, int groupe, int[] groupes, Objectif[] trouves) {
        int a = groupes[p.i], b = groupes[p.j];
        return a == groupe && (b == groupe || trouves[b] != null) || b == groupe && trouves[a] != null;
    }

    private static int groupeSuivant(List<Paire> paires, int[] groupes, Objectif[] trouves) {
        int choix = -1, max = 0;
        for (int g = 0; g < trouves.length; g++) {
            if (trouves[g] != null) continue;
            int soutien = 0;
            for (Paire p : paires) if (exploitable(p, g, groupes, trouves)) soutien += p.couples.length;
            if (soutien > max) {
                max = soutien;
                choix = g;
            }
        }
        return choix;
    }

    /**
     * Essaie chaque type d'objectif et toute une gamme de focales pour un groupe (ou tous si -1), et garde
     * l'hypothèse qui explique le plus de points communs. À égalité, l'objectif classique l'emporte, et surtout
     * celui qu'annonce l'EXIF. Seules sont essayées les hypothèses conformes à ce qu'a indiqué l'utilisateur.
     */
    private static Objectif balayer(List<Paire> paires, int[] groupes, Objectif[] gabarits, IndiceObjectif[] indices,
                                    Objectif[] trouves, int groupe) {
        IndiceObjectif indice = groupe >= 0 ? indices[groupe]
                : Arrays.stream(indices).distinct().count() == 1 ? indices[0] : IndiceObjectif.INCONNU;
        if (indice == null) indice = IndiceObjectif.INCONNU;
        List<Paire> meilleures = paires.subList(0, Math.min(40, paires.size()));
        List<Objectif> essais = new ArrayList<>();
        ajouterFocales(essais, Objectif.Type.RECTILIGNE, 0.23, 14);                // 130° à 4°
        ajouterFocales(essais, Objectif.Type.EQUISOLIDE, 0.12, 0.6);
        ajouterFocales(essais, Objectif.Type.EQUIDISTANT, 0.12, 0.6);
        if (indice.focaleConnue())                                                // peut sortir de la gamme ci-dessus
            for (Objectif.Type t : Objectif.Type.values()) essais.add(new Objectif(t, indice.focale(), 0, 0, Objectif.SANS_CERCLE));
        for (int g = 0; g < gabarits.length; g++) {
            Objectif gabarit = gabarits[g];
            if (gabarit.circulaire() && (groupe < 0 || g == groupe))
                essais.removeIf(o -> o.type() == Objectif.Type.RECTILIGNE
                        || !gabarit.essayer(o.type(), o.focale()).plausible());
        }
        if (indice.impose() && essais.stream().anyMatch(indice::accepte)) essais.retainAll(essais.stream().filter(indice::accepte).toList());
        boolean oriente = indice.focaleConnue() || indice.type() != null;
        IndiceObjectif attendu = indice;
        double[] scores = essais.parallelStream().mapToDouble(o -> {
            Objectif[] hypothese = new Objectif[gabarits.length];
            for (int g = 0; g < hypothese.length; g++)
                hypothese[g] = groupe < 0 || g == groupe ? gabarits[g].essayer(o.type(), o.focale()) : trouves[g];
            return score(meilleures, groupes, hypothese) * (o.type() == Objectif.Type.RECTILIGNE ? 1.03 : 1)
                    * (oriente && attendu.accepte(o) ? BONUS_INDICE : 1);
        }).toArray();
        int m = 0;
        for (int k = 1; k < scores.length; k++) if (scores[k] > scores[m]) m = k;
        return essais.get(m);
    }

    /** Nombre de points communs que l'hypothèse explique. */
    private static int score(List<Paire> paires, int[] groupes, Objectif[] hypothese) {
        return paires.stream().mapToInt(p -> ransac(p.couples, hypothese[groupes[p.i]],
                hypothese[groupes[p.j]], SEUIL_LARGE / 2, 150).valides).sum();
    }

    private static void ajouterFocales(List<Objectif> essais, Objectif.Type type, double min, double max) {
        for (double f = min; f <= max; f *= 1.065) essais.add(new Objectif(type, f, 0, 0, Objectif.SANS_CERCLE));
    }

    /**
     * Mesure le disque image d'un fisheye circulaire : au-delà, toutes les photos du groupe sont noires.
     * Le centre du disque est aussi une bonne estimation du centre optique.
     */
    private static Objectif mesurerDisque(List<Mat> photos) {
        Objectif sansDisque = new Objectif(1, 0, 0);
        if (photos.isEmpty()) return sansDisque;
        int l = photos.getFirst().cols(), h = photos.getFirst().rows();
        if (photos.stream().anyMatch(p -> p.cols() != l || p.rows() != h)) return sansDisque;
        boolean[][] eclaire = new boolean[h][l];
        for (Mat p : photos)
            try (UByteIndexer pixels = p.createIndexer()) {
                for (int y = 0; y < h; y++)
                    for (int x = 0; x < l; x++)
                        eclaire[y][x] |= pixels.get(y, x, 0) + pixels.get(y, x, 1) + pixels.get(y, x, 2) > 60;
            }
        int[] colonnes = new int[l], lignes = new int[h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < l; x++)
                if (eclaire[y][x]) {
                    colonnes[x]++;
                    lignes[y]++;
                }
        double cote = Math.max(l, h), cx = milieu(colonnes, h), cy = milieu(lignes, l), pas = 0.002;
        double coin = Math.hypot(l, h) / 2 / cote;
        for (double r = coin - 0.01; r > 0.15; r -= pas) {
            int allumes = 0, dedans = 0;
            for (int k = 0; k < 360; k++) {
                int x = (int) (cx + r * cote * Math.cos(Math.toRadians(k))), y = (int) (cy + r * cote * Math.sin(Math.toRadians(k)));
                if (x < 0 || y < 0 || x >= l || y >= h) continue;
                dedans++;
                if (eclaire[y][x]) allumes++;
            }
            if (allumes > Math.max(2, 0.06 * dedans)) return r > coin - 0.03 ? sansDisque : new Objectif(Objectif.Type.EQUIDISTANT, 1, 0, 0,
                    r - 2 * pas, (cx - l / 2.0) / cote, (cy - h / 2.0) / cote);
        }
        return sansDisque;
    }

    /** Milieu de la partie éclairée, ou milieu de la photo si elle touche un bord. */
    private static double milieu(int[] comptes, int longueur) {
        int debut = 0, fin = comptes.length - 1;
        while (debut < fin && comptes[debut] < 0.02 * longueur) debut++;
        while (fin > debut && comptes[fin] < 0.02 * longueur) fin--;
        int marge = comptes.length / 200;
        return debut <= marge || fin >= comptes.length - 1 - marge ? comptes.length / 2.0 : (debut + fin + 1) / 2.0;
    }

    /** Un écart angulaire multiplié par cette valeur devient une distance sur la photo. */
    private static double echelle(Objectif a, Objectif b) {
        return Math.sqrt(a.focale() * b.focale());
    }

    private static List<Lien> valider(List<Paire> paires, Objectif[] objectifs, int[] groupes, double seuil) {
        return paires.parallelStream().map(p -> {
            Objectif oi = objectifs[groupes[p.i]], oj = objectifs[groupes[p.j]];
            Rotations r = ransac(p.couples, oi, oj, seuil, 1500);
            if (r.relative == null || r.valides < COUPLES_MIN || r.valides < 8 + 0.2 * p.couples.length) return null;
            double[][] bons = Arrays.stream(p.couples)
                    .filter(c -> ecart(r.relative, oi.rayon(c[0], c[1]), oj.rayon(c[2], c[3])) * echelle(oi, oj) < seuil)
                    .toArray(double[][]::new);
            return new Lien(p.i, p.j, bons, r.relative);
        }).filter(Objects::nonNull).toList();
    }

    private static Rotations ransac(double[][] couples, Objectif oi, Objectif oj, double seuil, int essais) {
        int n = couples.length;
        double[][] a = new double[n][], b = new double[n][];
        for (int k = 0; k < n; k++) {
            a[k] = oi.rayon(couples[k][0], couples[k][1]);
            b[k] = oj.rayon(couples[k][2], couples[k][3]);
        }
        double limite = seuil / echelle(oi, oj);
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
    private static Ajustement placer(List<Lien> liens, List<Manuel> manuels, Objectif[] objectifs, int[] groupes, Suivi suivi) {
        int nombre = groupes.length;
        Ajustement a = new Ajustement(objectifs, groupes, new double[nombre][], manuels);
        Lien premier = Collections.max(liens, Comparator.comparingInt(l -> l.couples.length));
        a.rotations[premier.i] = Rotation.identite();
        Set<Integer> refusees = new HashSet<>();
        int ajustees = 0;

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
                a.optimiser(20, 0.002, Ajustement.FOCALE);
                a.optimiser(30, 0.002, Ajustement.DISTORSION);
                return a;
            }
            suivi.etape(t("Placement des photos…"), 0.6 + 0.2 * a.nombre() / nombre);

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
            // Dans une grande série, les photos se calent bien sur leurs voisines : l'ensemble n'est repris que de temps en temps.
            if (a.nombre() > GRANDE_SERIE && a.nombre() < 1.12 * ajustees) continue;
            ajustees = a.nombre();
            a.optimiser(6, 0.002, Ajustement.RIEN);                    // objectif figé : trop peu de photos pour le corriger
        }
    }

    /** Orientation déduite des points manuels reliant la photo à celles déjà placées ; null s'il en manque. */
    private static double[] depuisManuels(Ajustement a, int photo) {
        List<double[]> monde = new ArrayList<>(), locales = new ArrayList<>();
        for (Manuel m : a.manuels) {
            double[] c = m.couple;
            if (m.i == photo && m.j != photo && a.rotations[m.j] != null) {
                locales.add(a.objectif(m.i).rayon(c[0], c[1]));
                monde.add(Rotation.appliquer(a.rotations[m.j], a.objectif(m.j).rayon(c[2], c[3])));
            } else if (m.j == photo && m.i != photo && a.rotations[m.i] != null) {
                locales.add(a.objectif(m.j).rayon(c[2], c[3]));
                monde.add(Rotation.appliquer(a.rotations[m.i], a.objectif(m.i).rayon(c[0], c[1])));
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

    /** Inconnues : trois angles par photo, puis cinq paramètres par objectif. */
    static final class Ajustement {
        static final int RIEN = 0, FOCALE = 1, DISTORSION = 3, TOUT = 5;      // nombre de paramètres libres
        private static final int PARAMETRES = 5;
        private static final double PAS = 1e-5;
        /** Écarts attendus de k1, k2, dx, dy, et précision des mesures : dosent l'a priori. */
        private static final double[] TOLERANCES = {Double.POSITIVE_INFINITY, 0.1, 0.1, 0.01, 0.01};
        private static final double PRECISION = 0.0005;

        private final Objectif[] objectifs;
        private final double[][] centres;             // centres optiques mesurés, vers lesquels tend l'a priori
        private final int[] groupes;
        private final double[][] rotations;
        private final List<Lien> liens = new ArrayList<>();
        private final List<Manuel> manuels;

        private Ajustement(Objectif[] objectifs, int[] groupes, double[][] rotations, List<Manuel> manuels) {
            this.objectifs = objectifs;
            this.centres = Arrays.stream(objectifs).map(o -> new double[]{0, 0, 0, o.dx(), o.dy()}).toArray(double[][]::new);
            this.groupes = groupes;
            this.rotations = rotations;
            this.manuels = manuels;
        }

        /** Objectif de la photo indiquée. */
        Objectif objectif(int photo) {
            return objectifs[groupes[photo]];
        }

        /** Écart d'un point manuel, en fraction du grand côté ; ses deux photos doivent être placées. */
        double ecart(Manuel m) {
            return norme(residu(m.i, m.j, m.couple, objectifs, rotations));
        }

        /** Points manuels dont les deux photos sont placées. */
        private List<Manuel> manuelsActifs() {
            return manuels.stream().filter(m -> rotations[m.i] != null && rotations[m.j] != null).toList();
        }

        /** Nombre de photos placées. */
        int nombre() {
            return (int) Arrays.stream(rotations).filter(Objects::nonNull).count();
        }

        /** Nombre de détails du lien qui se rejoignent à moins de {@code seuil}. */
        int valides(Lien l, double seuil) {
            int n = 0;
            for (double[] c : l.couples) if (norme(residu(l.i, l.j, c, objectifs, rotations)) < seuil) n++;
            return n;
        }

        /** Nombre de détails de la paire qui se rejoignent à moins de {@code seuil}. */
        int valides(Paire p, double seuil) {
            return valides(new Lien(p.i, p.j, p.couples, null), seuil);
        }

        /** Points retenus entre les photos placées, avec leur écart. */
        List<Commun> communs() {
            return liens.stream().filter(l -> rotations[l.i] != null && rotations[l.j] != null)
                    .flatMap(l -> Arrays.stream(l.couples)
                            .map(c -> new Commun(l.i, l.j, c, norme(residu(l.i, l.j, c, objectifs, rotations))))).toList();
        }

        /** Écart médian : quelques mauvais points ne le changent pas. */
        double erreurMediane() {
            double[] e = liens.stream().flatMap(l -> Arrays.stream(l.couples)
                    .map(c -> norme(residu(l.i, l.j, c, objectifs, rotations)))).mapToDouble(x -> x).sorted().toArray();
            return e.length == 0 ? 0 : e[e.length / 2];
        }

        /** Écart entre les deux directions d'un même détail, ramené en distance sur la photo. */
        private double[] residu(int i, int j, double[] c, Objectif[] o, double[][] r) {
            Objectif oi = o[groupes[i]], oj = o[groupes[j]];
            double[] a = Rotation.appliquer(r[i], oi.rayon(c[0], c[1]));
            double[] b = Rotation.appliquer(r[j], oj.rayon(c[2], c[3]));
            double f = echelle(oi, oj);
            return new double[]{f * (a[0] - b[0]), f * (a[1] - b[1]), f * (a[2] - b[2])};
        }

        private static double norme(double[] v) {
            return Math.sqrt(Rotation.scalaire(v, v));
        }

        private static double poidsPriori(int parametre) {
            double t = TOLERANCES[parametre];
            return PRECISION * PRECISION / (t * t);
        }

        private double cout(Objectif[] o, double[][] r, double huber) {
            double choisis = 0;
            for (Manuel m : manuelsActifs()) {
                double e = norme(residu(m.i, m.j, m.couple, o, r));
                choisis += POIDS_MANUEL * (e <= ERREUR_SUSPECTE ? e * e : ERREUR_SUSPECTE * (2 * e - ERREUR_SUSPECTE));
            }
            for (int g = 0; g < o.length; g++) {
                double[] p = o[g].parametres();
                for (int k = 1; k < PARAMETRES; k++) choisis += poidsPriori(k) * Math.pow(p[k] - centres[g][k], 2);
            }
            return choisis + liens.parallelStream().mapToDouble(l -> {
                double s = 0;
                int pas = pas(l);
                for (int k = 0; k < l.couples.length; k += pas) {
                    double e = norme(residu(l.i, l.j, l.couples[k], o, r));
                    s += e <= huber ? e * e : huber * (2 * e - huber);
                }
                return s;
            }).sum();
        }

        /** Une grande série a bien assez de liens pour se contenter de moins de points sur chacun. */
        private int pas(Lien l) {
            return Math.max(1, l.couples.length / Math.clamp(POINTS_AJUSTES / Math.max(1, liens.size()), 40, COUPLES_MAX));
        }

        /** Le centre optique n'est ajusté que pour les fisheyes circulaires, où son effet est net. */
        private int libres(int groupe, int niveau) {
            boolean utilise = IntStream.range(0, groupes.length).anyMatch(i -> groupes[i] == groupe && rotations[i] != null);
            return !utilise ? 0 : objectifs[groupe].circulaire() ? niveau : Math.min(niveau, DISTORSION);
        }

        /** @param niveau {@link #RIEN}, {@link #FOCALE}, {@link #DISTORSION} ou {@link #TOUT} */
        void optimiser(int tours, double huber, int niveau) {
            int[] colonne = new int[rotations.length], libres = new int[objectifs.length];
            int n = 0;
            for (int i = 0; i < colonne.length; i++) colonne[i] = rotations[i] == null ? -1 : 3 * n++;
            for (int g = 0; g < libres.length; g++) libres[g] = libres(g, niveau);
            int optiques = 3 * n, taille = optiques + PARAMETRES * objectifs.length;
            double amorti = 1e-4, cout = cout(objectifs, rotations, huber);

            for (int tour = 0; tour < tours; tour++) {
                double[][] h = new double[taille][taille];
                double[] g = new double[taille];
                for (Lien l : liens)
                    for (int k = 0; k < l.couples.length; k += pas(l))
                        accumuler(l.i, l.j, l.couples[k], 1, colonne, libres, optiques, huber, h, g);
                for (Manuel m : manuelsActifs())
                    accumuler(m.i, m.j, m.couple, POIDS_MANUEL, colonne, libres, optiques, ERREUR_SUSPECTE, h, g);
                for (int o = 0; o < objectifs.length; o++) {
                    double[] p = objectifs[o].parametres();
                    for (int k = 0; k < PARAMETRES; k++) {
                        int c = optiques + PARAMETRES * o + k;
                        if (k >= libres[o]) h[c][c] = 1;               // paramètre figé
                        else {
                            h[c][c] += poidsPriori(k);
                            g[c] += poidsPriori(k) * (p[k] - centres[o][k]);
                        }
                    }
                }

                boolean progres = false;
                double gain = 0;
                for (int essai = 0; essai < 8 && !progres; essai++) {
                    double[] d = resoudre(h, g, amorti);
                    Objectif[] o = new Objectif[objectifs.length];
                    boolean plausible = true;
                    for (int k = 0; k < o.length; k++) {
                        double[] p = objectifs[k].parametres();
                        for (int q = 0; q < PARAMETRES; q++) p[q] -= d[optiques + PARAMETRES * k + q];
                        o[k] = objectifs[k].avec(p);
                        plausible &= o[k].plausible();
                    }
                    double[][] r = new double[rotations.length][];
                    for (int i = 0; i < r.length; i++)
                        if (colonne[i] >= 0) r[i] = Rotation.produit(Rotation.exponentielle(
                                -d[colonne[i]], -d[colonne[i] + 1], -d[colonne[i] + 2]), rotations[i]);
                    double nouveau = plausible ? cout(o, r, huber) : Double.MAX_VALUE;
                    if (nouveau < cout) {
                        gain = (cout - nouveau) / cout;
                        cout = nouveau;
                        System.arraycopy(o, 0, objectifs, 0, o.length);
                        System.arraycopy(r, 0, rotations, 0, r.length);
                        amorti = Math.max(1e-9, amorti / 5);
                        progres = true;
                    } else amorti *= 8;
                }
                if (!progres || gain < 1e-7) return;
            }
        }

        private void accumuler(int i, int k, double[] c, double importance, int[] colonne, int[] libres, int optiques,
                               double huber, double[][] h, double[] g) {
            int gi = groupes[i], gk = groupes[k];
            double f = echelle(objectifs[gi], objectifs[gk]);
            double[] e = residu(i, k, c, objectifs, rotations);
            double[] a = Rotation.appliquer(rotations[i], objectifs[gi].rayon(c[0], c[1]));
            double[] b = Rotation.appliquer(rotations[k], objectifs[gk].rayon(c[2], c[3]));
            double n = norme(e), poids = importance * (n <= huber ? 1 : huber / n);

            int total = 6 + libres[gi] + (gk == gi ? 0 : libres[gk]), m = 6;
            int[] col = new int[total];
            double[][] j = new double[total][];
            for (int p = 0; p < 3; p++) {
                col[p] = colonne[i] + p;
                col[3 + p] = colonne[k] + p;
            }
            j[0] = new double[]{0, -f * a[2], f * a[1]};                // dérivée de w × a
            j[1] = new double[]{f * a[2], 0, -f * a[0]};
            j[2] = new double[]{-f * a[1], f * a[0], 0};
            j[3] = new double[]{0, f * b[2], -f * b[1]};
            j[4] = new double[]{-f * b[2], 0, f * b[0]};
            j[5] = new double[]{f * b[1], -f * b[0], 0};
            for (int groupe : gk == gi ? new int[]{gi} : new int[]{gi, gk})
                for (int p = 0; p < libres[groupe]; p++) {
                    Objectif[] voisins = objectifs.clone();
                    double[] v = voisins[groupe].parametres();
                    v[p] += PAS;
                    voisins[groupe] = voisins[groupe].avec(v);
                    double[] s = residu(i, k, c, voisins, rotations);
                    col[m] = optiques + PARAMETRES * groupe + p;
                    j[m++] = new double[]{(s[0] - e[0]) / PAS, (s[1] - e[1]) / PAS, (s[2] - e[2]) / PAS};
                }
            for (int p = 0; p < total; p++) {
                g[col[p]] += poids * Rotation.scalaire(j[p], e);
                for (int q = 0; q < total; q++) h[col[p]][col[q]] += poids * Rotation.scalaire(j[p], j[q]);
            }
        }

        /**
         * Résout (H + amortissement) d = g par factorisation de Cholesky. Une photo n'est liée qu'à ses voisines : les zéros
         * du début de chaque ligne le restent, et sont sautés. Seule la moitié inférieure de {@code h} est lue.
         */
        static double[] resoudre(double[][] h, double[] g, double amorti) {
            int n = g.length;
            double[][] c = new double[n][];
            int[] debut = new int[n];
            for (int i = 0; i < n; i++) {
                double[] ci = c[i] = new double[i + 1];
                while (debut[i] < i && h[i][debut[i]] == 0) debut[i]++;
                for (int j = debut[i]; j <= i; j++) {
                    double s = i == j ? h[i][i] * (1 + amorti) + 1e-9 : h[i][j];
                    double[] cj = c[j];
                    for (int k = Math.max(debut[i], debut[j]); k < j; k++) s -= ci[k] * cj[k];
                    ci[j] = i == j ? Math.sqrt(Math.max(s, 1e-12)) : s / cj[j];
                }
            }
            double[] x = g.clone();
            for (int i = 0; i < n; i++) {
                for (int k = debut[i]; k < i; k++) x[i] -= c[i][k] * x[k];
                x[i] /= c[i][i];
            }
            for (int i = n - 1; i >= 0; i--) {
                x[i] /= c[i][i];
                for (int k = debut[i]; k < i; k++) x[k] -= c[i][k] * x[i];      // ligne par ligne, bien plus rapide qu'en colonne
            }
            return x;
        }
    }
}
