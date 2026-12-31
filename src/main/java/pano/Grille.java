package pano;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static pano.Langue.t;

/**
 * Photos prises en lignes et en colonnes régulières, comme le font les têtes motorisées et la plupart des images gigapixel.
 * Dit quelles photos sont voisines, et où placer celles qui n'ont aucun détail. Le coin de départ se déduit des photos.
 *
 * @param colonnes nombre de photos sur une ligne
 * @param rangees  nombre de lignes
 */
record Grille(int colonnes, int rangees, Parcours parcours) {

    /** Ordre dans lequel les photos ont été prises. */
    enum Parcours {
        AUTO("Reconnu par le programme"), LIGNES("Ligne par ligne, toujours dans le même sens"), LIGNES_ALTERNEES("Ligne par ligne, en aller-retour"),
        COLONNES("Colonne par colonne, toujours dans le même sens"), COLONNES_ALTERNEES("Colonne par colonne, en aller-retour");

        private final String libelle;

        Parcours(String libelle) {
            this.libelle = libelle;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    private static final List<Parcours> PRECIS = List.of(Parcours.LIGNES, Parcours.LIGNES_ALTERNEES, Parcours.COLONNES, Parcours.COLONNES_ALTERNEES);
    /** Écart toléré entre une photo et sa place, en part de l'intervalle entre deux photos. */
    private static final double TOLERANCE = 0.35;
    /** Une photo a peu de détails en dessous de cette part de ce qu'ont les autres. */
    private static final double PAUVRE = 0.3;
    /** En dessous, une disposition régulière peut être un hasard. */
    private static final int MINIMUM_RECONNU = 6;

    /**
     * Place des photos retenues dans la série complète.
     *
     * @param indiquee grille donnée par l'utilisateur ; null pour la reconnaître
     * @param rangs    rang de prise de vue de chaque photo, y compris les photos écartées
     * @param total    nombre de photos de la série
     * @param placees  photos à laisser, car l'utilisateur les a placées
     */
    record Serie(Grille indiquee, int[] rangs, int total, Set<Integer> placees) {

        /** Vrai si deux photos peuvent se recouvrir d'après la grille indiquée. */
        boolean voisines(int i, int j) {
            return indiquee == null || indiquee.voisines(rangs[i], rangs[j], total);
        }
    }

    /** Vrai si une série de cette longueur peut remplir la grille : complète, ou coupée dans sa dernière ligne, ou en plusieurs expositions. */
    boolean convient(int total) {
        int cases = colonnes * rangees, manque = cases - total;
        if (cases < 2 || total < 2) return false;
        if (manque <= 0) return total % cases == 0;
        boolean lignes = parcours != Parcours.COLONNES && parcours != Parcours.COLONNES_ALTERNEES, parColonne = parcours != Parcours.LIGNES && parcours != Parcours.LIGNES_ALTERNEES;
        return lignes && rangees > 1 && manque < colonnes || parColonne && colonnes > 1 && manque < rangees;
    }

    private int[] place(int rang, int total, Parcours p) {
        int k = rang / Math.max(1, total / (colonnes * rangees));
        boolean lignes = p == Parcours.LIGNES || p == Parcours.LIGNES_ALTERNEES;
        int longueur = lignes ? colonnes : rangees, a = k % longueur, b = k / longueur;
        if ((p == Parcours.LIGNES_ALTERNEES || p == Parcours.COLONNES_ALTERNEES) && b % 2 == 1) a = longueur - 1 - a;
        return lignes ? new int[]{a, b} : new int[]{b, a};
    }

    private List<Parcours> essais() {
        return parcours == Parcours.AUTO ? PRECIS : List.of(parcours);
    }

    /** Vrai si les deux photos sont à deux cases au plus, dans l'un des parcours possibles ; une ligne peut faire le tour complet. */
    private boolean voisines(int a, int b, int total) {
        for (Parcours p : essais()) {
            int[] u = place(a, total, p), v = place(b, total, p);
            int dc = Math.abs(u[0] - v[0]);
            if (Math.min(dc, colonnes - dc) + Math.abs(u[1] - v[1]) <= 2) return true;
        }
        return false;
    }

    /**
     * Ajoute au calage la grille reconnue et les photos restées seules, à leur place. Sans grille indiquée, seules sont placées les
     * photos presque sans détail : une autre qui ne se raccorde pas vient sans doute d'ailleurs.
     *
     * @param details nombre de détails trouvés sur chaque photo
     */
    static AlignementSpherique.Resultat completer(AlignementSpherique.Resultat alignement, Serie serie, int[] details) {
        int posees = alignement.utilisees().size();
        List<Grille> candidates = new ArrayList<>();
        if (serie.indiquee != null) {
            if (posees >= 3 && serie.indiquee.convient(serie.total)) candidates.add(serie.indiquee);
        } else if (posees >= Math.max(MINIMUM_RECONNU, 0.6 * serie.total))
            for (int c = 2; c <= serie.total / 2; c++) if (serie.total % c == 0) candidates.add(new Grille(c, serie.total / c, Parcours.AUTO));
        Modele meilleur = null;
        for (Grille g : candidates)
            for (Parcours p : g.essais()) {
                Modele m = Modele.ajuster(new Grille(g.colonnes, g.rangees, p), alignement, serie);
                if (m != null && (meilleur == null || m.accord > meilleur.accord)) meilleur = m;
            }
        if (meilleur == null) return alignement;

        double[][] rotations = alignement.rotations().clone();
        Set<Integer> reprises = new TreeSet<>(alignement.reprises());
        double habituel = mediane(alignement.utilisees().stream().mapToDouble(i -> details[i]).toArray());
        for (int i = 0; i < rotations.length; i++) {
            if (rotations[i] != null || serie.placees.contains(i) || serie.indiquee == null && details[i] > PAUVRE * habituel) continue;
            rotations[i] = meilleur.rotation(i);
            reprises.add(i);
        }
        return alignement.avecReprises(rotations, reprises).avec(meilleur.grille);
    }

    private static double mediane(double[] v) {
        if (v.length == 0) return Double.NaN;
        Arrays.sort(v);
        return v[v.length / 2];
    }

    private static double ramener(double angle) {
        return Math.IEEEremainder(angle, 2 * Math.PI);
    }

    /** Une photo d'azimut, de hauteur et de roulis donnés, en radians. */
    static double[] rotation(double azimut, double hauteur, double roulis) {
        return Rotation.produit(Rotation.produit(Rotation.exponentielle(0, azimut, 0), Rotation.exponentielle(-hauteur, 0, 0)), Rotation.exponentielle(0, 0, roulis));
    }

    private static double[] angles(double[] r) {
        double azimut = Math.atan2(r[2], r[8]), hauteur = Math.asin(Math.clamp(r[5], -1, 1));
        double[] reste = Rotation.produit(Rotation.transposee(rotation(azimut, hauteur, 0)), r);
        return new double[]{azimut, hauteur, Math.atan2(reste[3], reste[0])};
    }

    /** Angles prévus dans chaque case : ils varient régulièrement avec la colonne et la ligne. */
    private static final class Modele {
        private final Grille grille;
        private final int[][] places;
        private final double[][] angles;                      // null si la photo n'est pas raccordée
        private final double[][] coefficients = new double[3][3];      // de l'azimut, de la hauteur et du roulis : base, par colonne, par ligne
        private double[][] ecarts;                            // null si la photo n'est pas à sa place
        private double accord;

        private Modele(Grille grille, AlignementSpherique.Resultat alignement, Serie serie) {
            this.grille = grille;
            places = Arrays.stream(serie.rangs).mapToObj(r -> grille.place(r, serie.total, grille.parcours)).toArray(int[][]::new);
            angles = Arrays.stream(alignement.rotations()).map(r -> r == null ? null : angles(r)).toArray(double[][]::new);
            for (int i : alignement.reprises()) angles[i] = null;
        }

        /** Null si les photos raccordées ne suivent pas cette grille. */
        static Modele ajuster(Grille grille, AlignementSpherique.Resultat alignement, Serie serie) {
            Modele m = new Modele(grille, alignement, serie);
            int posees = (int) Arrays.stream(m.angles).filter(a -> a != null).count();
            if (!m.amorcer()) return null;
            for (int tour = 0; tour < 3; tour++) if (!m.affiner()) return null;
            int bonnes = (int) Arrays.stream(m.ecarts).filter(e -> e != null).count();
            boolean sure = serie.indiquee != null;
            double pasAzimut = Math.abs(m.coefficients[0][1]), pasHauteur = Math.abs(m.coefficients[1][2]);
            double vue = Math.toRadians(alignement.optiques().stream().mapToDouble(Objectif::angleDeVue).max().orElse(360));
            // Une grille se parcourt en largeur par l'azimut et en hauteur par la hauteur, d'un pas assez grand mais sans dépasser la photo.
            if (grille.colonnes > 1 && (pasAzimut < 0.03 * vue || Math.abs(m.coefficients[1][1]) > 0.35 * pasAzimut)) return null;
            if (grille.rangees > 1 && (pasHauteur < 0.03 * vue || pasHauteur > 1.3 * vue)) return null;
            if (bonnes < (sure ? 0.7 : 0.9) * posees) return null;
            m.accord = (double) bonnes / posees - m.irregularite();
            return sure || m.irregularite() < 0.15 ? m : null;
        }

        /** Intervalle entre deux photos : la médiane des écarts entre voisines, qu'une photo mal placée ne change pas. */
        private boolean amorcer() {
            int[][] cases = new int[grille.colonnes][grille.rangees];
            for (int[] c : cases) Arrays.fill(c, -1);
            int repere = -1;
            for (int i = 0; i < places.length; i++)
                if (angles[i] != null && places[i][0] < grille.colonnes && places[i][1] < grille.rangees) cases[places[i][0]][places[i][1]] = repere = i;
            if (repere < 0) return false;
            for (int sens = 0; sens < 2; sens++) {
                if ((sens == 0 ? grille.colonnes : grille.rangees) == 1) continue;
                List<double[]> pas = new ArrayList<>();
                for (int c = sens == 0 ? 1 : 0; c < grille.colonnes; c++)
                    for (int l = sens; l < grille.rangees; l++) {
                        int i = cases[c][l], j = sens == 0 ? cases[c - 1][l] : cases[c][l - 1];
                        if (i >= 0 && j >= 0) pas.add(new double[]{ramener(angles[i][0] - angles[j][0]), angles[i][1] - angles[j][1]});
                    }
                if (pas.isEmpty()) return false;
                for (int k = 0; k < 2; k++) {
                    int angle = k;
                    coefficients[k][1 + sens] = mediane(pas.stream().mapToDouble(p -> p[angle]).toArray());
                }
            }
            for (int k = 0; k < 3; k++) {
                double x = 0, y = 0;
                for (int i = 0; i < places.length; i++) {
                    if (angles[i] == null) continue;
                    double e = angles[i][k] - prevu(i, k);
                    x += Math.cos(e);
                    y += Math.sin(e);
                }
                coefficients[k][0] = Math.atan2(y, x);
            }
            return true;
        }

        private double prevu(int i, int k) {
            return coefficients[k][0] + coefficients[k][1] * places[i][0] + coefficients[k][2] * places[i][1];
        }

        /** Écarte les photos loin de leur place, puis règle le modèle sur les autres. */
        private boolean affiner() {
            double pasAzimut = Math.abs(coefficients[0][1]), pasHauteur = Math.abs(coefficients[1][2]);
            if (grille.colonnes == 1) pasAzimut = pasHauteur;
            if (grille.rangees == 1) pasHauteur = pasAzimut;
            ecarts = new double[places.length][];
            for (int i = 0; i < places.length; i++) {
                if (angles[i] == null) continue;
                double[] e = new double[3];
                for (int k = 0; k < 3; k++) e[k] = ramener(angles[i][k] - prevu(i, k));
                if (Math.abs(e[0]) < TOLERANCE * pasAzimut && Math.abs(e[1]) < TOLERANCE * pasHauteur) ecarts[i] = e;
            }
            int[] bonnes = IntStream.range(0, places.length).filter(i -> ecarts[i] != null).toArray();
            if (bonnes.length < 3) return false;
            double c = Arrays.stream(bonnes).mapToDouble(i -> places[i][0]).average().orElse(0), l = Arrays.stream(bonnes).mapToDouble(i -> places[i][1]).average().orElse(0);
            for (int k = 0; k < 3; k++) {
                double[][] h = new double[3][3];
                double[] g = new double[3];
                for (int i : bonnes) {
                    double[] v = {1, places[i][0] - c, places[i][1] - l};
                    for (int p = 0; p < 3; p++) {
                        g[p] += v[p] * ecarts[i][k];
                        for (int q = 0; q < 3; q++) h[p][q] += v[p] * v[q];
                    }
                }
                double[] d = AlignementSpherique.Ajustement.resoudre(h, g, 0);
                coefficients[k][0] += d[0] - d[1] * c - d[2] * l;
                coefficients[k][1] += d[1];
                coefficients[k][2] += d[2];
                for (int i : bonnes) ecarts[i][k] -= d[0] + d[1] * (places[i][0] - c) + d[2] * (places[i][1] - l);
            }
            return true;
        }

        /** Écart moyen des photos à leur place, en part de l'intervalle. */
        private double irregularite() {
            double pasAzimut = Math.abs(coefficients[0][1]), pasHauteur = Math.abs(coefficients[1][2]);
            return Arrays.stream(ecarts).filter(e -> e != null).mapToDouble(e -> Math.max(grille.colonnes == 1 ? 0 : Math.abs(e[0]) / pasAzimut,
                    grille.rangees == 1 ? 0 : Math.abs(e[1]) / pasHauteur)).average().orElse(1);
        }

        /** Orientation de la case de la photo, corrigée comme ses voisines : la tête n'est jamais parfaitement régulière. */
        double[] rotation(int i) {
            double[] a = new double[3];
            double somme = 0;
            for (int j = 0; j < places.length; j++) {
                if (ecarts[j] == null) continue;
                double poids = 1e-6 + Math.exp(-(Math.pow(places[j][0] - places[i][0], 2) + Math.pow(places[j][1] - places[i][1], 2)) / 2);
                somme += poids;
                for (int k = 0; k < 3; k++) a[k] += poids * ecarts[j][k];
            }
            for (int k = 0; k < 3; k++) a[k] = prevu(i, k) + a[k] / somme;
            return Grille.rotation(a[0], a[1], a[2]);
        }
    }
}
