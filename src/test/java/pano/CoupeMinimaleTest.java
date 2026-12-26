package pano;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CoupeMinimaleTest {

    /** Compare à la recherche exhaustive sur de petits graphes aléatoires. */
    @Test
    void trouveLeCoutMinimal() {
        Random r = new Random(1);
        for (int essai = 0; essai < 3000; essai++) {
            int n = 2 + r.nextInt(8), m = r.nextInt(3 * n);
            int[][] choix = new int[n][2], liens = new int[m][3];
            CoupeMinimale coupe = new CoupeMinimale(n, m);
            for (int i = 0; i < n; i++) {
                choix[i][0] = r.nextInt(12);
                choix[i][1] = r.nextInt(12);
                coupe.choix(i, choix[i][0], choix[i][1]);
            }
            for (int[] l : liens) {
                l[0] = r.nextInt(n);
                l[1] = (l[0] + 1 + r.nextInt(n - 1)) % n;
                l[2] = r.nextInt(10);
                coupe.separation(l[0], l[1], l[2]);
            }
            int min = Integer.MAX_VALUE;
            for (int masque = 0; masque < 1 << n; masque++) min = Math.min(min, cout(masque, choix, liens));
            boolean[] cote = coupe.couper();
            int trouve = 0;
            for (int i = 0; i < n; i++) if (cote[i]) trouve |= 1 << i;
            assertEquals(min, cout(trouve, choix, liens), "essai " + essai);
        }
    }

    private static int cout(int masque, int[][] choix, int[][] liens) {
        int total = 0;
        for (int i = 0; i < choix.length; i++) total += choix[i][masque >> i & 1];
        for (int[] l : liens) if ((masque >> l[0] & 1) == 0 && (masque >> l[1] & 1) == 1) total += l[2];
        return total;
    }
}
