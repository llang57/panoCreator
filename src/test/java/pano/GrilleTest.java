package pano;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GrilleTest {

    private static final Objectif TELE = new Objectif(0.5 / Math.tan(Math.toRadians(5)), 0, 0);      // 10° de large

    /** Orientations d'une série prise en grille, la tête étant juste à 0,3° près ; {@code dc} et {@code dl} : pas en degrés, avec leur sens. */
    private static double[][] serie(Grille g, int total, double dc, double dl) {
        Random r = new Random(4);
        double[] penche = Rotation.exponentielle(0.01, 0, 0.015);
        double[][] rotations = new double[total][];
        int fois = Math.max(1, total / (g.colonnes() * g.rangees()));
        for (int k = 0; k < total; k++) {
            int n = k / fois;
            boolean lignes = g.parcours().name().startsWith("LIGNES"), retour = g.parcours().name().endsWith("ALTERNEES");
            int longueur = lignes ? g.colonnes() : g.rangees(), a = n % longueur, b = n / longueur;
            if (retour && b % 2 == 1) a = longueur - 1 - a;
            int c = lignes ? a : b, l = lignes ? b : a;
            rotations[k] = Rotation.produit(penche, Grille.rotation(Math.toRadians(170 + c * dc + 0.3 * r.nextGaussian()), Math.toRadians(-12 + l * dl + 0.3 * r.nextGaussian()), 0.02));
        }
        return rotations;
    }

    private static AlignementSpherique.Resultat completer(Grille indiquee, double[][] rotations, int details, int... absentes) {
        double[][] r = rotations.clone();
        int[] d = new int[r.length];
        Arrays.fill(d, 2000);
        for (int i : absentes) {
            r[i] = null;
            d[i] = details;
        }
        var a = new AlignementSpherique.Resultat(new Objectif[]{TELE}, new int[r.length], r, 0, new double[0], List.of());
        return Grille.completer(a, new Grille.Serie(indiquee, IntStream.range(0, r.length).toArray(), r.length, Set.of()), d);
    }

    /** Quel que soit l'ordre et le coin de départ, la grille est reconnue et la photo sans détail mise à sa place. */
    @Test
    void reconnaitTousLesParcours() {
        for (var p : List.of(Grille.Parcours.LIGNES, Grille.Parcours.LIGNES_ALTERNEES, Grille.Parcours.COLONNES, Grille.Parcours.COLONNES_ALTERNEES))
            for (double[] pas : new double[][]{{7, 5}, {-7, 5}, {7, -5}, {-7, -5}}) {
                Grille g = new Grille(6, 4, p);
                double[][] r = serie(g, 24, pas[0], pas[1]);
                var a = completer(null, r, 10, 0, 9);
                assertEquals(g, a.grille(), p + Arrays.toString(pas));
                assertEquals(Set.of(0, 9), a.reprises());
                for (int i : a.reprises()) assertTrue(Math.toDegrees(Gabarit.ecart(r[i], a.rotations()[i])) < 1.2, p + " photo " + i);
            }
    }

    @Test
    void neDevineQueDansLesCasClairs() {
        Grille g = new Grille(4, 3, Grille.Parcours.LIGNES);
        double[][] r = serie(g, 12, 7, 5);
        // Une photo riche en détails, que rien ne raccorde, vient sans doute d'ailleurs ; l'utilisateur peut dire le contraire.
        assertFalse(completer(null, r, 1500, 5).utilisees().contains(5));
        assertTrue(completer(new Grille(4, 3, Grille.Parcours.AUTO), r, 1500, 5).utilisees().contains(5));
        // Photos dans le désordre : pas de grille.
        double[][] melange = IntStream.range(0, 12).mapToObj(i -> r[(i * 5 + 3) % 12]).toArray(double[][]::new);
        assertNull(completer(null, melange, 10, 5).grille());
        assertNull(completer(new Grille(4, 3, Grille.Parcours.AUTO), melange, 10, 5).grille());
        assertNull(completer(new Grille(6, 2, Grille.Parcours.AUTO), r, 10, 5).grille());
    }

    /** Une seule ligne, un tour complet, une dernière ligne incomplète, plusieurs expositions. */
    @Test
    void suitUneGrilleIndiquee() {
        for (var cas : List.of(new Object[]{new Grille(9, 1, Grille.Parcours.LIGNES), 9, 7.0}, new Object[]{new Grille(36, 2, Grille.Parcours.LIGNES), 72, 10.0},
                new Object[]{new Grille(5, 4, Grille.Parcours.LIGNES), 17, -7.0}, new Object[]{new Grille(4, 3, Grille.Parcours.LIGNES_ALTERNEES), 36, 7.0})) {
            Grille g = (Grille) cas[0];
            int total = (int) cas[1];
            assertTrue(g.convient(total));
            double[][] r = serie(g, total, (double) cas[2], 5);
            var a = completer(new Grille(g.colonnes(), g.rangees(), Grille.Parcours.AUTO), r, 10, 4);
            assertNotNull(a.grille(), g.toString());
            assertTrue(Math.toDegrees(Gabarit.ecart(r[4], a.rotations()[4])) < 1.2, g.toString());
        }
        assertFalse(new Grille(5, 4, Grille.Parcours.AUTO).convient(15));
        assertFalse(new Grille(5, 4, Grille.Parcours.AUTO).convient(21));
        assertFalse(new Grille(9, 1, Grille.Parcours.AUTO).convient(8));
        assertFalse(new Grille(5, 4, Grille.Parcours.COLONNES).convient(16));
        assertEquals(new Grille(8, 7, Grille.Parcours.AUTO), FenetreGrille.proposer(56));
        var serie = new Grille.Serie(new Grille(8, 7, Grille.Parcours.LIGNES), IntStream.range(0, 56).toArray(), 56, Set.of());
        assertTrue(serie.voisines(0, 8) && serie.voisines(0, 9) && serie.voisines(0, 7) && !serie.voisines(0, 3) && !serie.voisines(0, 24));
    }
}
