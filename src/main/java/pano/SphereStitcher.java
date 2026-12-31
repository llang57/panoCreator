package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_imgproc.boundingRect;

/** Assemble une photo sphérique 360° × 180° : calage sur les photos réduites, rendu à la taille voulue. */
class SphereStitcher {

    /**
     * Calage indépendant de la résolution : celui de l'aperçu resservira à l'export.
     *
     * @param alignement orientation des photos à dessiner ; une pile n'y figure que par sa référence
     * @param piles      expositions différentes d'une même vue, à fusionner avant l'assemblage
     * @param reduites   photos réduites, piles fusionnées
     * @param tons       dosage des expositions fusionnées
     * @param masques    zones peintes, par indice de photo
     */
    record Calage(AlignementSpherique.Resultat alignement, Exposition exposition, Coutures coutures,
                  List<FusionExpositions.Pile> piles, List<Mat> reduites, Tons tons, Map<Integer, Masque> masques) {

        /** Indices de toutes les photos qui contribuent au panorama. */
        Set<Integer> utilisees() {
            Set<Integer> toutes = new TreeSet<>(alignement.utilisees());
            for (var pile : piles) for (int i : pile.autres()) toutes.add(i);
            return toutes;
        }

        /** Remplace la référence de chaque pile par la photo fusionnée, aux dimensions {@code tailles}. */
        RenduSpherique.Source source(RenduSpherique.Source originales, int[][] tailles) {
            return i -> {
                for (var pile : piles)
                    if (pile.reference() == i) return FusionExpositions.fusionner(originales, pile, tailles[i][0], tailles[i][1], tons);
                return originales.photo(i);
            };
        }
    }

    /** @param grille indiquée par l'utilisateur au moment de la comparaison ; null sinon */
    private record Memoire(List<Mat> photos, Grille grille, AlignementSpherique.Detection detection) {
    }

    private static final int MEMOIRES = 3;
    /** Évite de tout recomparer après l'ajout d'un point, ou quand on écarte une photo puis la remet. La dernière en tête. */
    private final List<Memoire> memoires = new ArrayList<>();
    private final RenduSpherique rendu = new RenduSpherique();

    /** Toutes les photos sont supposées prises avec le même objectif. */
    Calage caler(List<Mat> reduites, boolean carteGraphique, Suivi suivi) throws StitchException {
        return caler(reduites, new int[reduites.size()], List.of(), Map.of(), carteGraphique, suivi);
    }

    /**
     * @param groupes   numéro d'objectif de chaque photo
     * @param positions orientation donnée à la main, par indice ; ignorée si la photo se raccorde autrement
     */
    Calage caler(List<Mat> reduites, int[] groupes, List<AlignementSpherique.Manuel> manuels,
                 Map<Integer, Position> positions, boolean carteGraphique, Suivi suivi)
            throws StitchException {
        return caler(reduites, groupes, List.of(), manuels, List.of(), positions, Map.of(), null, carteGraphique, suivi);
    }

    /**
     * @param indices objectif présumé de chaque groupe ; liste vide si on ne sait rien
     * @param ecartes points trouvés par le programme, à ne pas utiliser
     * @param gabarit orientation des photos dans un projet pris de la même façon, par indice
     * @param serie   place des photos dans une grille à reconnaître ou à suivre ; null pour l'ignorer
     */
    Calage caler(List<Mat> reduites, int[] groupes, List<IndiceObjectif> indices, List<AlignementSpherique.Manuel> manuels,
                 List<AlignementSpherique.Manuel> ecartes, Map<Integer, Position> positions, Map<Integer, double[]> gabarit, Grille.Serie serie, boolean carteGraphique, Suivi suivi)
            throws StitchException {
        var alignement = aligner(reduites, groupes, indices, manuels, ecartes, gabarit, serie, carteGraphique, suivi);
        double[][] rotations = alignement.rotations();
        positions.forEach((i, position) -> {
            if (rotations[i] == null) rotations[i] = position.rotation();
        });
        return completer(reduites, alignement, suivi);
    }

    /** Cale les photos sans point supprimé ni placement manuel. */
    AlignementSpherique.Resultat aligner(List<Mat> reduites, int[] groupes, List<IndiceObjectif> indices,
                                         List<AlignementSpherique.Manuel> manuels, boolean carteGraphique, Suivi suivi) throws StitchException {
        return aligner(reduites, groupes, indices, manuels, List.of(), Map.of(), null, carteGraphique, suivi);
    }

    /** Première partie du calage : orientation des photos et objectif. */
    AlignementSpherique.Resultat aligner(List<Mat> reduites, int[] groupes, List<IndiceObjectif> indices, List<AlignementSpherique.Manuel> manuels,
                                         List<AlignementSpherique.Manuel> ecartes, Map<Integer, double[]> gabarit, Grille.Serie serie, boolean carteGraphique, Suivi suivi)
            throws StitchException {
        if (serie != null && serie.indiquee() != null) try {
            var suivie = aligner(detecter(reduites, groupes, serie, carteGraphique, suivi), indices, manuels, ecartes, gabarit, serie, carteGraphique, suivi);
            if (suivie.grille() != null) return suivie;
        } catch (StitchException e) {
            // Une grille mal indiquée ne doit pas empêcher l'assemblage : on recommence sans elle.
        }
        return aligner(detecter(reduites, groupes, null, carteGraphique, suivi), indices, manuels, ecartes, gabarit, serie, carteGraphique, suivi);
    }

    private static AlignementSpherique.Resultat aligner(AlignementSpherique.Detection detection, List<IndiceObjectif> indices, List<AlignementSpherique.Manuel> manuels,
                                                        List<AlignementSpherique.Manuel> ecartes, Map<Integer, double[]> gabarit, Grille.Serie serie,
                                                        boolean carteGraphique, Suivi suivi) throws StitchException {
        var alignement = Gabarit.completer(new AlignementSpherique(carteGraphique).aligner(detection.sans(ecartes), indices, manuels, suivi), gabarit);
        return serie == null ? alignement : Grille.completer(alignement, serie, detection.details);
    }

    /** Trouve les détails communs, ou reprend ceux déjà trouvés pour les mêmes photos et la même grille. */
    AlignementSpherique.Detection detecter(List<Mat> reduites, int[] groupes, Grille.Serie serie, boolean carteGraphique, Suivi suivi) throws StitchException {
        if (reduites.size() > RenduSpherique.PHOTOS_MAX)
            throw new StitchException(t("Trop de photos : {0} au maximum.", RenduSpherique.PHOTOS_MAX));
        Grille grille = serie == null ? null : serie.indiquee();
        Memoire memoire = memoires.stream().filter(m -> java.util.Objects.equals(m.grille, grille) && m.photos.equals(reduites)).findFirst().orElse(null);
        if (memoire == null) memoire = new Memoire(List.copyOf(reduites), grille, new AlignementSpherique(carteGraphique).detecter(reduites, groupes, serie, suivi));
        memoires.remove(memoire);
        memoires.addFirst(memoire);
        if (memoires.size() > MEMOIRES) memoires.removeLast();
        return memoire.detection;
    }

    /**
     * Vrai si les photos raccordées forment une photo sphérique plutôt qu'un panorama : au moins 70 % de la sphère.
     * Un tour complet sur une seule rangée en couvre la moitié environ, trois rangées plus de 90 %.
     */
    static boolean couvreSphere(AlignementSpherique.Resultat alignement, List<Mat> reduites) {
        List<Projection> vues = alignement.utilisees().stream().map(i -> new Projection(alignement.objectif(i),
                alignement.rotations()[i], reduites.get(i).cols(), reduites.get(i).rows())).toList();
        int essais = 2000, couverts = 0;
        double[] p = new double[3];
        for (int k = 0; k < essais; k++) {            // directions réparties uniformément, en spirale
            double y = 1 - (2 * k + 1.0) / essais, r = Math.sqrt(1 - y * y), a = k * Math.PI * (3 - Math.sqrt(5));
            if (vues.stream().anyMatch(v -> v.projeter(r * Math.cos(a), y, r * Math.sin(a), p) && v.marge(p[0], p[1]) > 0)) couverts++;
        }
        return couverts >= 0.7 * essais;
    }

    /** Seconde partie : luminosité et raccords. */
    Calage completer(List<Mat> reduites, AlignementSpherique.Resultat alignement, Suivi suivi) {
        List<FusionExpositions.Pile> piles = FusionExpositions.detecter(reduites, alignement);
        if (!piles.isEmpty()) suivi.etape(t("Fusion des expositions…"), 0.93);
        List<Mat> vues = fusionner(reduites, piles, Tons.NEUTRE);
        double[][] rotations = alignement.rotations().clone();
        for (var pile : piles) {
            for (int i : pile.autres()) rotations[i] = null;
        }
        var retenues = alignement.avec(rotations);
        suivi.etape(t("Harmonisation de la luminosité…"), 0.95);
        Exposition exposition = Exposition.estimer(vues, retenues);
        return new Calage(retenues, exposition,
                Coutures.calculer(vues, retenues, exposition, Map.of(), (m, f) -> suivi.etape(m, 0.95 + 0.05 * f)), piles, vues, Tons.NEUTRE, Map.of());
    }

    /** Même calage, raccords refaits d'après d'autres masques. */
    static Calage masquer(Calage calage, Map<Integer, Masque> masques, Suivi suivi) {
        if (calage.masques.equals(masques)) return calage;
        return new Calage(calage.alignement, calage.exposition, Coutures.calculer(calage.reduites, calage.alignement, calage.exposition,
                parVue(calage.piles, masques), suivi), calage.piles, calage.reduites, calage.tons, masques);
    }

    /** Les expositions d'une même vue ne font qu'une image : leurs masques aussi. */
    private static Map<Integer, Masque> parVue(List<FusionExpositions.Pile> piles, Map<Integer, Masque> masques) {
        Map<Integer, Masque> parVue = new HashMap<>(masques);
        for (var pile : piles) {
            List<Masque> peints = new ArrayList<>();
            if (parVue.containsKey(pile.reference())) peints.add(parVue.get(pile.reference()));
            for (int i : pile.autres()) if (parVue.containsKey(i)) peints.add(parVue.remove(i));
            if (!peints.isEmpty()) parVue.put(pile.reference(), Masque.reunir(peints));
        }
        return parVue;
    }

    /** Part de la sphère qu'un masque devait effacer mais que cette photo est seule à montrer. */
    static double nonRemplace(Calage calage) {
        return calage.masques.isEmpty() ? 0
                : calage.coutures.nonRemplace(calage.reduites, calage.alignement, parVue(calage.piles, calage.masques));
    }

    /** Même calage avec un autre dosage des expositions ; {@code originales} : photos réduites avant fusion. */
    static Calage doser(Calage calage, List<Mat> originales, Tons tons) {
        if (calage.piles.isEmpty() || calage.tons.equals(tons)) return calage;
        List<Mat> vues = fusionner(originales, calage.piles, tons);
        return new Calage(calage.alignement, Exposition.estimer(vues, calage.alignement), calage.coutures,
                calage.piles, vues, tons, calage.masques);
    }

    /** Copie de la liste où la référence de chaque pile est remplacée par la fusion. */
    private static List<Mat> fusionner(List<Mat> reduites, List<FusionExpositions.Pile> piles, Tons tons) {
        List<Mat> vues = new ArrayList<>(reduites);
        List<Mat> fusions = piles.parallelStream().map(pile -> {
            Mat reference = reduites.get(pile.reference());
            try {
                return FusionExpositions.fusionner(reduites::get, pile, reference.cols(), reference.rows(), tons);
            } catch (IOException e) {
                throw new UncheckedIOException(e);        // impossible : les photos réduites sont en mémoire
            }
        }).toList();
        for (int k = 0; k < fusions.size(); k++) vues.set(piles.get(k).reference(), fusions.get(k));
        return vues;
    }

    /** Fait pivoter un panorama partiel pour que la zone vide tombe derrière, au raccord ±180°. */
    static Calage recentrer(Calage calage) {
        Coutures c = calage.coutures;
        int l = c.largeur(), debut = 0, vide = 0, meilleurDebut = 0, meilleur = 0;
        boolean[] milieu = c.colonnes(1 / 6.0);
        boolean[] occupee = IntStream.range(0, l).anyMatch(x -> milieu[x]) ? milieu : c.colonnes(0);      // sinon, tout est au sol ou au ciel
        for (int x = 0; x < 2 * l; x++) {                 // deux tours : la zone vide peut chevaucher le bord
            if (occupee[x % l]) vide = 0;
            else if (++vide == 1) debut = x;
            if (vide > meilleur && vide <= l) {
                meilleur = vide;
                meilleurDebut = debut;
            }
        }
        if (meilleur == 0) return calage;
        int decalage = (meilleurDebut + meilleur / 2) % l;      // cette colonne passe au bord gauche
        return orienter(calage, Rotation.exponentielle(0, -2 * Math.PI * decalage / l, 0));
    }

    /** Fait pivoter tout le panorama, raccords compris. */
    static Calage orienter(Calage calage, double[] pivot) {
        double[][] rotations = calage.alignement.rotations().clone();
        for (int i = 0; i < rotations.length; i++)
            if (rotations[i] != null) rotations[i] = Rotation.produit(pivot, rotations[i]);
        return new Calage(calage.alignement.avec(rotations), calage.exposition, calage.coutures.tourner(pivot),
                calage.piles, calage.reduites, calage.tons, calage.masques);
    }

    /** Partie utile d'un panorama partiel : sans aucun bord noir, ou simplement là où il y a une image. Le centre choisi reste au centre. */
    static Rect cadre(RenduSpherique.Resultat rendu, boolean sansBordNoir, Cadrage cadrage) {
        int l = rendu.masque().cols(), h = rendu.masque().rows();      // la partie calculée est centrée quand il le faut
        boolean ch = cadrage.centreHorizontal(), cv = cadrage.centreVertical();
        if (sansBordNoir) {
            Rect r = PanoramaStitcher.cadreUtile(rendu.masque(), ch, cv);
            if (r.width() > 0 && r.height() > 0) return r;
        }
        Rect r = boundingRect(rendu.masque());
        if (r.width() == 0 || r.height() == 0) return new Rect(0, 0, l, h);
        int x = ch ? Math.min(r.x(), l - r.x() - r.width()) : r.x(), y = cv ? Math.min(r.y(), h - r.y() - r.height()) : r.y();
        return new Rect(x, y, ch ? l - 2 * x : r.width(), cv ? h - 2 * y : r.height());
    }

    /** Partie de la sphère à calculer : tout pour une photo 360°, là où il y a des photos pour un panorama. */
    static Fenetre.Zone zone(Calage oriente, Cadrage cadrage, boolean simple) {
        return simple ? oriente.coutures.etendue(cadrage) : Fenetre.Zone.ENTIERE;
    }

    /** Aperçu, à partir des photos réduites. */
    RenduSpherique.Resultat apercu(Calage calage, Fenetre.Zone zone, int largeurMax, Suivi suivi) throws IOException {
        int[][] tailles = calage.reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
        int largeur = RenduSpherique.largeurIdeale(calage.alignement, tailles, zone, largeurMax, largeurMax);
        return rendu.dessiner(calage.reduites::get, tailles, calage.alignement, calage.exposition, calage.coutures, zone.dans(largeur, largeur / 2), false, suivi);
    }

    /** Le même aperçu, sans combler les fentes. */
    RenduSpherique.Resultat apercuBrut(Calage calage, Fenetre.Zone zone, int largeurMax) throws IOException {
        int[][] tailles = calage.reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
        int largeur = RenduSpherique.largeurIdeale(calage.alignement, tailles, zone, largeurMax, largeurMax);
        return morceau(calage.reduites::get, tailles, calage, zone.dans(largeur, largeur / 2), false);
    }

    /** Dessine la sphère entière en 8 bits par couleur. */
    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage,
                                     int largeurMax, Suivi suivi) throws IOException {
        return dessiner(source, tailles, calage, largeurMax, false, suivi);
    }

    /** Dessine la sphère entière. */
    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage,
                                     int largeurMax, boolean fin, Suivi suivi) throws IOException {
        return dessiner(source, tailles, calage, Fenetre.Zone.ENTIERE, largeurMax, fin, suivi);
    }

    /**
     * @param source photos d'origine ; les piles sont fusionnées au passage
     * @param fin    résultat en 16 bits par couleur plutôt que 8
     */
    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage, Fenetre.Zone zone,
                                     int largeurMax, boolean fin, Suivi suivi) throws IOException {
        int largeur = RenduSpherique.largeurIdeale(calage.alignement, tailles, zone, largeurMax, RenduSpherique.COTE_MAX);
        int[][] utiles = utiles(calage, tailles, largeur);
        return rendu.dessiner(calage.source(source, utiles), utiles, calage.alignement, calage.exposition, calage.coutures,
                zone.dans(largeur, largeur / 2), fin, suivi);
    }

    /** Une partie de la sphère, sans combler les fentes ; photos et tailles telles que les donnent {@link Calage#source} et {@link #utiles}. */
    RenduSpherique.Resultat morceau(RenduSpherique.Source source, int[][] utiles, Calage calage, Fenetre f, boolean fin) throws IOException {
        return rendu.assembler(source, utiles, calage.alignement, calage.exposition, calage.coutures, f, fin, (m, k) -> { });
    }

    /** Taille à laquelle lire chaque photo : fusionner une pile plus fin que le panorama coûterait des gigaoctets pour rien. */
    static int[][] utiles(Calage calage, int[][] tailles, int largeur) {
        int[][] utiles = tailles.clone();
        for (var pile : calage.piles) {
            int[] t = tailles[pile.reference()];
            double echelle = Math.min(1, 1.1 * largeur / (2 * Math.PI * pile.objectif().focale() * Math.max(t[0], t[1])));
            utiles[pile.reference()] = new int[]{(int) Math.round(t[0] * echelle), (int) Math.round(t[1] * echelle)};
        }
        return utiles;
    }

    /** Largeur de la sphère entière à l'export, pour des photos de ces tailles. */
    static int largeurExport(Calage calage, int[][] tailles, Fenetre.Zone zone) {
        return RenduSpherique.largeurIdeale(calage.alignement, tailles, zone, largeurMaxExport(), RenduSpherique.COTE_MAX);
    }

    /** Mémoire de l'ordinateur, en octets. */
    static long memoire() {
        return ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
    }

    /** Plus grande largeur raisonnable : la fusion demande environ 25 octets par pixel de panorama. */
    static int largeurMaxExport() {
        long memoire = memoire() >> 30;
        return memoire >= 20 ? 16384 : memoire >= 11 ? 12288 : 8192;
    }
}
