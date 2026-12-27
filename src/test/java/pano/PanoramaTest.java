package pano;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PanoramaTest {

    /** Image dont la couleur donne la direction : rouge = longitude, vert = latitude. */
    private static Panorama directions(Champ champ) {
        int[] pixels = new int[champ.largeur() * champ.hauteur()];
        for (int y = 0; y < champ.hauteur(); y++)
            for (int x = 0; x < champ.largeur(); x++)
                pixels[y * champ.largeur() + x] = 0xFF000000 | (champ.gauche() + x) * 256 / champ.total() << 16
                        | (champ.haut() + y) * 512 / champ.total() << 8;
        return new Panorama(List.of(new Panorama.Niveau(champ.largeur(), champ.hauteur(), pixels)), champ);
    }

    private static int centre(Panorama p, double lacet, double elevation) {
        int[] vue = new int[101 * 101];
        p.dessiner(Math.toRadians(lacet), Math.toRadians(elevation), 100, 101, 101, vue);
        return vue[50 * 101 + 50];
    }

    private static void verifier(Panorama p, double lacet, double elevation) {
        int c = centre(p, lacet, elevation);
        assertEquals((lacet / 360 + 0.5) * 256, c >> 16 & 255, 1.5, "longitude");
        assertEquals((0.5 - elevation / 180) * 256, c >> 8 & 255, 1.5, "latitude");
    }

    @Test
    void regardeDansLaBonneDirection() {
        Panorama sphere = directions(Champ.complet(1024, 512));
        for (double[] d : new double[][]{{0, 0}, {90, 0}, {-120, 30}, {45, -60}}) verifier(sphere, d[0], d[1]);
        assertEquals(centre(sphere, 100, 10), centre(sphere, 460, 10));     // un tour de plus
    }

    @Test
    void placeUnPanoramaPartiel() {
        Panorama partiel = directions(new Champ(1024, 300, 200, 400, 100));
        verifier(partiel, 0, 0);
        verifier(partiel, -40, 5);
        assertEquals(0xFF000000, centre(partiel, 120, 0), "hors de l'image");
        assertEquals(0xFF000000, centre(partiel, 0, 60), "au-dessus de l'image");
    }

    @Test
    void supposeUnChampPlausible() {
        assertEquals(360, Champ.suppose(8000, 1000).horizontal());
        assertEquals(50, Champ.suppose(3000, 1000).vertical(), 0.1);
        Champ carre = Champ.suppose(1000, 1000);
        assertTrue(carre.gauche() >= 0 && carre.haut() >= 0);
    }
}
