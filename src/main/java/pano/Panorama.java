package pano;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Panorama équirectangulaire prêt à être regardé de l'intérieur.
 *
 * @param niveaux image de plus en plus réduite, pour ne pas scintiller en vue large
 * @param champ   place de l'image dans la sphère complète ; seuls ses angles comptent, pas sa définition
 */
record Panorama(List<Niveau> niveaux, Champ champ) {

    /** Pixels opaques au format 0xAARRGGBB. */
    record Niveau(int largeur, int hauteur, int[] pixels) {
    }

    private static final int NOIR = 0xFF000000;

    /**
     * Dessine ce que voit un observateur placé au centre.
     *
     * @param lacet      direction regardée en radians, 0 au centre de la sphère, positif vers la droite
     * @param hauteurVue 0 à l'horizon, positif vers le haut
     * @param focale     en pixels de la vue
     */
    void dessiner(double lacet, double hauteurVue, double focale, int l, int h, int[] sortie) {
        double tour = 2 * Math.PI, pas = tour / champ.total();
        double gauche = champ.gauche() * pas - Math.PI, largeur = champ.largeur() * pas;
        double haut = champ.haut() * pas - Math.PI / 2, hauteur = champ.hauteur() * pas;
        boolean complet = champ.largeur() >= champ.total();

        Niveau n = niveaux.getFirst();
        for (Niveau reduit : niveaux) if (reduit.largeur / largeur >= focale) n = reduit;
        Niveau source = n;
        double sin = Math.sin(hauteurVue), cos = Math.cos(hauteurVue);
        IntStream.range(0, h).parallel().forEach(j -> {
            double y = j + 0.5 - h / 2.0, z = y * sin + focale * cos;
            y = y * cos - focale * sin;
            for (int i = 0; i < l; i++) {
                double x = i + 0.5 - l / 2.0;
                double u = lacet + Math.atan2(x, z) - gauche;
                u -= tour * Math.floor(u / tour);
                double v = Math.atan2(y, Math.sqrt(x * x + z * z)) - haut;
                sortie[j * l + i] = u > largeur || v < 0 || v > hauteur ? NOIR
                        : lire(source, u / largeur * source.largeur - 0.5, v / hauteur * source.hauteur - 0.5, complet);
            }
        });
    }

    /** Couleur au point (x, y), interpolée entre les quatre pixels voisins. Un tour complet se referme sur lui-même. */
    static int lire(Niveau n, double x, double y, boolean complet) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        int fx = (int) ((x - x0) * 256), fy = (int) ((y - y0) * 256);
        int x1 = x0 + 1, y1 = Math.min(y0 + 1, n.hauteur - 1);
        y0 = Math.max(y0, 0);
        if (complet) {
            x0 = Math.floorMod(x0, n.largeur);
            x1 = Math.floorMod(x1, n.largeur);
        } else {
            x0 = Math.max(x0, 0);
            x1 = Math.min(x1, n.largeur - 1);
        }
        int a = n.pixels[y0 * n.largeur + x0], b = n.pixels[y0 * n.largeur + x1];
        int c = n.pixels[y1 * n.largeur + x0], d = n.pixels[y1 * n.largeur + x1];
        int resultat = NOIR;
        for (int s = 0; s <= 16; s += 8) {
            int dessus = (a >> s & 255) * (256 - fx) + (b >> s & 255) * fx;
            int dessous = (c >> s & 255) * (256 - fx) + (d >> s & 255) * fx;
            resultat |= (dessus * (256 - fy) + dessous * fy + 32768 >> 16) << s;
        }
        return resultat;
    }
}
