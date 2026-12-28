package pano;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Orientation des photos d'un panorama déjà réussi, pris de la même façon : avec une tête panoramique, les photos se suivent
 * toujours dans les mêmes directions. Sert à placer celles qui n'ont aucun détail, comme un ciel ou un plafond uni.
 */
final class Gabarit {

    /** Écart toléré, en radians, entre les directions des deux séries : une tête crantée est juste à un ou deux degrés. */
    private static final double TOLERANCE = Math.toRadians(4);

    private Gabarit() {
    }

    /**
     * Ajoute au calage les photos restées seules, à la place qu'elles ont dans le modèle. Ne change rien si les photos
     * raccordées ne confirment pas que les deux séries se ressemblent.
     *
     * @param modele orientation dans le modèle, par indice de photo
     */
    static AlignementSpherique.Resultat completer(AlignementSpherique.Resultat alignement, Map<Integer, double[]> modele) {
        double[][] rotations = alignement.rotations().clone();
        Set<Integer> reprises = new TreeSet<>();
        List<double[]> axes = new ArrayList<>(), pivots = new ArrayList<>();
        for (int i : alignement.utilisees()) {
            double[] m = modele.get(i);
            if (m == null) continue;
            axes.add(visee(m));
            pivots.add(Rotation.produit(rotations[i], Rotation.transposee(m)));
        }
        if (pivots.size() < 2) return alignement;
        // Une photo mal raccordée ne doit pas fausser les autres : on garde celles qui s'accordent avec la plupart.
        double[] mediane = pivots.stream().min(java.util.Comparator.comparingDouble(p -> mediane(pivots, p))).orElseThrow();
        if (mediane(pivots, mediane) > TOLERANCE) return alignement;
        for (var e : modele.entrySet()) {
            int i = e.getKey();
            if (rotations[i] != null) continue;
            double[] somme = new double[9], visee = visee(e.getValue());
            for (int k = 0; k < pivots.size(); k++) {
                if (ecart(pivots.get(k), mediane) > 2 * TOLERANCE) continue;
                // Les photos voisines renseignent mieux : l'erreur d'un calage grandit avec la distance.
                double poids = 1e-3 + Math.exp(-4 * (1 - Rotation.scalaire(axes.get(k), visee)));
                for (int c = 0; c < 9; c++) somme[c] += poids * pivots.get(k)[c];
            }
            rotations[i] = Rotation.produit(orthogonale(somme), e.getValue());
            reprises.add(i);
        }
        return reprises.isEmpty() ? alignement : alignement.avecReprises(rotations, reprises);
    }

    private static double[] visee(double[] rotation) {
        return new double[]{rotation[2], rotation[5], rotation[8]};
    }

    private static double mediane(List<double[]> pivots, double[] p) {
        double[] ecarts = pivots.stream().filter(q -> q != p).mapToDouble(q -> ecart(p, q)).sorted().toArray();
        return ecarts[ecarts.length / 2];
    }

    /** Angle de la rotation qui passe de l'une à l'autre. */
    static double ecart(double[] a, double[] b) {
        double trace = 0;
        for (int c = 0; c < 9; c++) trace += a[c] * b[c];
        return Math.acos(Math.clamp((trace - 1) / 2, -1, 1));
    }

    /** Rotation proche d'une moyenne de rotations voisines. */
    private static double[] orthogonale(double[] m) {
        double[] x = Rotation.unitaire(Arrays.copyOfRange(m, 0, 3)), y = Arrays.copyOfRange(m, 3, 6);
        double s = Rotation.scalaire(x, y);
        y = Rotation.unitaire(new double[]{y[0] - s * x[0], y[1] - s * x[1], y[2] - s * x[2]});
        double[] z = Rotation.vectoriel(x, y);
        return new double[]{x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2]};
    }
}
