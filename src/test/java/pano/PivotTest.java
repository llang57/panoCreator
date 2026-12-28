package pano;

import org.junit.jupiter.api.Test;

import java.util.List;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PivotTest {

    private static final double[] ENTIER = {0, 0, 1, 1};

    /** Dégradé où la couleur indique la direction : bleu pour la longitude, vert pour la latitude. */
    private static Pivot pivot(ProjectionSortie type, double[] cadre) {
        int l = 720, h = 360;
        int[] pixels = new int[l * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < l; x++) pixels[y * l + x] = 0xFF000000 | (y * 255 / h) << 8 | Math.abs(x - 360) * 255 / 360;
        return new Pivot(new Panorama.Niveau(l, h, pixels), new MiseAPlat(type), cadre);
    }

    private static int[] couleur(int[] image, int l, int h, double u, double v) {
        int p = image[(int) (v * h) * l + (int) (u * l)];
        return new int[]{p & 255, p >> 8 & 255};
    }

    @Test
    void leDetailSaisiSuitLaSouris() {
        for (ProjectionSortie type : ProjectionSortie.values()) {
            boolean planete = type == ProjectionSortie.PLANETE || type == ProjectionSortie.TUNNEL;
            Pivot p = pivot(type, ENTIER);
            double[] a = planete ? new double[]{0.7, 0.4} : new double[]{0.6, 0.5}, b = planete ? new double[]{0.6, 0.7} : new double[]{0.45, 0.5};
            // Un quart de tour exactement autour du centre d'une planète garderait la distance : on la rétablit ici.
            if (planete) {
                double r = Math.hypot(0.2, 0.1), t = Math.atan2(0.2, 0.1);
                b = new double[]{0.5 + r * Math.cos(t), 0.5 + r * Math.sin(t)};
            }
            Cadrage c = p.glisser(Cadrage.NEUTRE, a, b, Pivot.Geste.TOURNER, 1);
            int l = 400, h = 400;
            int[] avant = couleur(p.dessiner(Rotation.identite(), l, h), l, h, a[0], a[1]), apres = couleur(p.dessiner(c.rotation(), l, h), l, h, b[0], b[1]);
            assertEquals(avant[0], apres[0], 4, type + " longitude");
            assertEquals(avant[1], apres[1], 4, type + " latitude");
        }
    }

    @Test
    void chaqueGesteFaitUneSeuleChose() {
        Pivot p = pivot(ProjectionSortie.EQUIRECTANGULAIRE, new double[]{0.25, 0.25, 0.5, 0.5});
        // Vers le bas de 10 % d'une image qui montre 90° de haut : l'horizon descend de 9°.
        double[] bas = p.glisser(Cadrage.NEUTRE, new double[]{0.5, 0.5}, new double[]{0.52, 0.6}, Pivot.Geste.BASCULER, 2).rotation();
        assertArrayEquals(Cadrage.NEUTRE.basculer(-9).rotation(), bas, 1e-9);
        double[] droite = p.glisser(Cadrage.NEUTRE, new double[]{0.5, 0.5}, new double[]{0.6, 0.55}, Pivot.Geste.TOURNER, 2).rotation();
        assertArrayEquals(Rotation.exponentielle(0, Math.toRadians(18), 0), droite, 1e-9);
        // Un huitième de tour dans le sens horaire, en pixels, dans une image deux fois plus large que haute.
        double[] penchee = p.glisser(Cadrage.NEUTRE, new double[]{0.75, 0.5}, new double[]{0.75, 1}, Pivot.Geste.PENCHER, 2).rotation();
        assertArrayEquals(Cadrage.NEUTRE.pencher(45).rotation(), penchee, 1e-9);
    }

    @Test
    void annuleEtRetablit() {
        AtomicInteger comparaisons = new AtomicInteger();
        Historique<String> h = new Historique<>((a, b) -> {
            comparaisons.incrementAndGet();
            return a.equalsIgnoreCase(b);
        });
        h.recommencer("a");
        h.noter("A");
        assertFalse(h.peutAnnuler(), "rien n'a changé");
        h.noter("b");
        h.noter("c");
        assertEquals("b", h.annuler());
        assertEquals("A", h.annuler());
        assertFalse(h.peutAnnuler());
        assertEquals("b", h.retablir());
        h.noter("d");
        assertFalse(h.peutRetablir(), "un nouveau choix remplace la suite");
        assertEquals("b", h.annuler());
        assertEquals(4, comparaisons.get());
    }

    // ---- Murs suivis à la souris ----

    /** Position, dans une image équirectangulaire, du point à cette hauteur d'un mur vertical, l'appareil étant penché. */
    private static double[] vu(double[] penche, double azimut, double hauteur) {
        double[] d = Rotation.unitaire(Rotation.appliquer(penche, new double[]{Math.sin(azimut), -hauteur, Math.cos(azimut)}));
        return new double[]{Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5, Math.asin(d[1]) / Math.PI + 0.5};
    }

    @Test
    void remetLesMursDAplomb() {
        double[] penche = Rotation.exponentielle(Math.toRadians(8), 0, Math.toRadians(-5));
        Pivot pivot = new Pivot(null, new MiseAPlat(ProjectionSortie.EQUIRECTANGULAIRE), new double[]{0, 0, 1, 1});
        Cadrage depart = Cadrage.NEUTRE.centrer(0.6, 0.4, false);
        List<double[]> murs = new java.util.ArrayList<>();
        for (double azimut : new double[]{-0.6, 0.9}) {
            double[] tourne = Rotation.produit(depart.rotation(), penche);
            murs.add(pivot.mur(depart, vu(tourne, azimut, 0.8), vu(tourne, azimut, -0.3)));
        }
        Cadrage droit = depart.aplomb(murs);
        double[] haut = Rotation.appliquer(Rotation.produit(droit.rotation(), penche), new double[]{0, -1, 0});
        assertArrayEquals(new double[]{0, -1, 0}, haut, 2e-3);
        assertTrue(droit.centreHorizontal());

        // Une seule ligne : ce mur-là devient vertical, d'aussi peu que possible.
        Cadrage un = Cadrage.NEUTRE.aplomb(List.of(pivot.mur(Cadrage.NEUTRE, vu(penche, 0.2, 0.8), vu(penche, 0.2, -0.5))));
        double[] a = vu(Rotation.produit(un.rotation(), penche), 0.2, 0.8), b = vu(Rotation.produit(un.rotation(), penche), 0.2, -0.5);
        assertEquals(a[0], b[0], 5e-4);
        double[] n = un.rotation();
        assertTrue(Math.acos((n[0] + n[4] + n[8] - 1) / 2) < Math.toRadians(8));

        assertNull(pivot.mur(Cadrage.NEUTRE, new double[]{0.4, 0.5}, new double[]{0.5, 0.51}), "ligne couchée");
        assertNull(pivot.mur(Cadrage.NEUTRE, new double[]{0.4, 0.5}, new double[]{0.4, 0.505}), "ligne trop courte");
    }
}
