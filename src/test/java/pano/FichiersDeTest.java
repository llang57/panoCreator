package pano;

import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.opencv.opencv_core.Mat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Écrit des TIFF et des DNG minimaux, sans compression. */
final class FichiersDeTest {

    private record Balise(int numero, int type, int nombre, byte[] valeur) {
    }

    private FichiersDeTest() {
    }

    /** TIFF en couleurs ; {@code donnees} contient les lignes telles qu'elles seront écrites. */
    static void tiff(Path fichier, int largeur, int hauteur, int bits, byte[] donnees) throws IOException {
        List<Balise> b = base(largeur, hauteur, 2, 3, donnees.length);
        b.add(2, courts(258, bits, bits, bits));
        ecrire(fichier, b, donnees);
    }

    /** RAW d'un capteur à matrice de Bayer RVGB, 14 bits. {@code lineaire} : BGR à virgule, 1 = saturation. */
    static void dng(Path fichier, Mat lineaire, String modele, int orientation) throws IOException {
        int l = lineaire.cols() / 2 * 2, h = lineaire.rows() / 2 * 2, blanc = 16383;
        ByteBuffer pixels = ByteBuffer.allocate(2 * l * h).order(ByteOrder.LITTLE_ENDIAN);
        try (FloatIndexer p = lineaire.createIndexer()) {
            for (int y = 0; y < h; y++)
                for (int x = 0; x < l; x++) {
                    int canal = 2 - (y % 2 + x % 2);              // rouge, vert / vert, bleu
                    pixels.putShort((short) Math.round(blanc * Math.clamp(p.get(y, x, canal), 0f, 1f)));
                }
        }
        List<Balise> b = base(l, h, 32803, 1, pixels.capacity());
        b.add(2, courts(258, 16));
        b.add(5, texte(271, "Essai"));
        b.add(6, texte(272, modele));
        b.add(7, courts(274, orientation));
        b.sort(java.util.Comparator.comparingInt(Balise::numero));
        b.add(courts(33421, 2, 2));
        b.add(new Balise(33422, 1, 4, new byte[]{0, 1, 1, 2}));
        b.add(new Balise(50706, 1, 4, new byte[]{1, 4, 0, 0}));
        b.add(texte(50708, "Essai " + modele));
        b.add(courts(50717, blanc));
        // Matrice XYZ (D65) vers sRVB linéaire : ce capteur voit exactement les couleurs sRVB.
        double[] m = {3.2406, -1.5372, -0.4986, -0.9689, 1.8758, 0.0415, 0.0557, -0.2040, 1.0570};
        ByteBuffer matrice = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN);
        for (double v : m) matrice.putInt((int) Math.round(v * 10000)).putInt(10000);
        b.add(new Balise(50721, 10, 9, matrice.array()));
        ByteBuffer neutre = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        for (int k = 0; k < 3; k++) neutre.putInt(1).putInt(1);
        b.add(new Balise(50728, 5, 3, neutre.array()));
        b.add(courts(50778, 21));
        ecrire(fichier, b, pixels.array());
    }

    private static List<Balise> base(int largeur, int hauteur, int interpretation, int canaux, int octets) {
        return new ArrayList<>(List.of(longs(256, largeur), longs(257, hauteur), courts(259, 1),
                courts(262, interpretation), longs(273, 0), courts(277, canaux), longs(278, hauteur),
                longs(279, octets), courts(284, 1)));
    }

    private static Balise courts(int numero, int... valeurs) {
        ByteBuffer b = ByteBuffer.allocate(2 * valeurs.length).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : valeurs) b.putShort((short) v);
        return new Balise(numero, 3, valeurs.length, b.array());
    }

    private static Balise longs(int numero, int valeur) {
        return new Balise(numero, 4, 1, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(valeur).array());
    }

    private static Balise texte(int numero, String texte) {
        byte[] t = (texte + "\0").getBytes(StandardCharsets.US_ASCII);
        return new Balise(numero, 2, t.length, t);
    }

    private static void ecrire(Path fichier, List<Balise> balises, byte[] donnees) throws IOException {
        int suite = 8 + 2 + 12 * balises.size() + 4, taille = suite;
        for (Balise b : balises) if (b.valeur.length > 4) taille += b.valeur.length + b.valeur.length % 2;
        ByteBuffer sortie = ByteBuffer.allocate(taille + donnees.length).order(ByteOrder.LITTLE_ENDIAN);
        sortie.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8).putShort((short) balises.size());
        for (Balise b : balises) {
            sortie.putShort((short) b.numero).putShort((short) b.type).putInt(b.nombre);
            if (b.numero == 273) sortie.putInt(taille);
            else if (b.valeur.length <= 4) sortie.put(b.valeur).position(sortie.position() + 4 - b.valeur.length);
            else {
                sortie.putInt(suite);
                sortie.put(suite, b.valeur);
                suite += b.valeur.length + b.valeur.length % 2;
            }
        }
        sortie.putInt(0).position(taille).put(donnees);
        Files.write(fichier, sortie.array());
    }
}
