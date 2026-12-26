package pano;

import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.javacpp.indexer.UShortIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.junit.jupiter.api.Assertions.*;

/** Lecture des RAW et des images de plus de 8 bits par couleur, écriture en 16 bits. */
class FormatsTest {

    private static final int L = 64, H = 40;
    private final ImageService images = new ImageService();
    @TempDir
    Path dossier;

    /** Dégradé 12 bits : rouge selon x, vert selon y, bleu constant. */
    private static int valeur(int x, int y, int canal) {
        return canal == 0 ? 4095 * x / (L - 1) : canal == 1 ? 4095 * y / (H - 1) : 1000;
    }

    private void verifierDegrade(Path fichier) throws IOException {
        try (Mat image = images.charger(fichier); UShortIndexer p = image.createIndexer()) {
            assertEquals(CV_16UC3, image.type());
            for (int y = 0; y < H; y++)
                for (int x = 0; x < L; x++)
                    for (int c = 0; c < 3; c++)
                        assertEquals(valeur(x, y, c) * 16.0, p.get(y, x, 2 - c), 17, "x=" + x + " y=" + y + " canal " + c);
        }
        Photo photo = images.importer(fichier).getFirst();
        assertTrue(photo.fine());
        assertEquals(CV_8UC3, photo.reduite().type());
        assertEquals(1000 / 16.0, mean(photo.reduite()).get(0), 1);
    }

    @Test
    void litUnTiff12BitsCompact() throws IOException {
        ByteBuffer b = ByteBuffer.allocate(L * H * 9 / 2);
        for (int y = 0; y < H; y++)
            for (int k = 0; k < 3 * L; k += 2) {
                int v = valeur(k / 3, y, k % 3), w = valeur((k + 1) / 3, y, (k + 1) % 3);
                b.put((byte) (v >> 4)).put((byte) (v << 4 | w >> 8)).put((byte) w);
            }
        FichiersDeTest.tiff(dossier.resolve("a.tif"), L, H, 12, b.array());
        verifierDegrade(dossier.resolve("a.tif"));
    }

    /** Valeurs 12 bits telles quelles dans un fichier 16 bits, ou étalées sur toute l'échelle. */
    @Test
    void litUnTiff16Bits() throws IOException {
        for (int facteur : new int[]{1, 16}) {
            ByteBuffer b = ByteBuffer.allocate(L * H * 6).order(ByteOrder.LITTLE_ENDIAN);
            for (int y = 0; y < H; y++)
                for (int k = 0; k < 3 * L; k++) b.putShort((short) (facteur * valeur(k / 3, y, k % 3)));
            Path fichier = dossier.resolve(facteur + ".tif");
            FichiersDeTest.tiff(fichier, L, H, 16, b.array());
            verifierDegrade(fichier);
        }
    }

    @Test
    void enregistreEn16Bits() throws IOException {
        Mat image = new Mat(H, L, CV_16UC3, new Scalar(12345, 30001, 65535, 0));
        for (String nom : List.of("é.tif", "é.png")) {
            images.enregistrer(image, dossier.resolve(nom));
            try (Mat relue = images.charger(dossier.resolve(nom)); UShortIndexer p = relue.createIndexer()) {
                assertEquals(12345, p.get(3, 5, 0), nom);
                assertEquals(30001, p.get(3, 5, 1), nom);
            }
        }
        images.enregistrer(image, dossier.resolve("é.jpg"));
        assertEquals(CV_8UC3, images.charger(dossier.resolve("é.jpg")).type());
    }

    @Test
    void developpeUnRaw() throws IOException {
        Path fichier = dossier.resolve("photo.DNG");
        FichiersDeTest.dng(fichier, new Mat(300, 400, CV_32FC3, new Scalar(0.1, 0.1, 0.1, 0)), "M1", 1);
        Photo photo = images.importer(fichier).getFirst();
        assertTrue(photo.fine());
        assertTrue(photo.optique().contains("M1"), photo.optique());
        try (Mat pleine = images.charger(photo)) {                  // vérifie aussi que les dimensions annoncées sont justes
            assertEquals(CV_16UC3, pleine.type());
            assertEquals(400, pleine.cols(), 16);
            Scalar m = mean(pleine);
            // Gris neutre à 10 % : 2x/(1+x) = 18,2 %, soit 46,4 % une fois en sRVB.
            for (int c = 0; c < 3; c++) assertEquals(0.464, m.get(c) / 65535, 0.02, "canal " + c);
        }
        Files.write(fichier, new byte[5000]);
        assertThrows(IOException.class, () -> images.importer(fichier));
    }

    /** Appareil tenu verticalement : l'image est redressée, et l'aperçu annonce les bonnes dimensions. */
    @Test
    void redresseUnRawVertical() throws IOException {
        Mat capteur = new Mat(300, 400, CV_32FC3, new Scalar(0.05, 0.05, 0.05, 0));
        new Mat(capteur, new org.bytedeco.opencv.opencv_core.Rect(0, 0, 200, 300)).put(new Scalar(0.4, 0.4, 0.4, 0));
        Path fichier = dossier.resolve("vertical.dng");
        FichiersDeTest.dng(fichier, capteur, "M1", 6);                  // à tourner d'un quart de tour à droite
        Photo photo = images.importer(fichier).getFirst();
        assertTrue(photo.hauteur() > photo.largeur());
        try (Mat pleine = images.charger(photo); UShortIndexer p = pleine.createIndexer()) {
            int x = pleine.cols() / 2, h = pleine.rows();
            assertTrue(p.get(h / 4, x, 1) > p.get(3 * h / 4, x, 1), "la gauche du capteur passe en haut");
        }
    }

    @Test
    void ecarteLeJpegQuiDoubleUnRaw() {
        List<Path> gardes = MainController.sansDoublonsRaw(
                List.of(Path.of("a/1.CR2"), Path.of("a/1.jpg"), Path.of("a/1.HEIC"), Path.of("a/2.JPG"), Path.of("b/1.jpg"), Path.of("a/1.tif")));
        assertEquals(List.of(Path.of("a/1.CR2"), Path.of("a/2.JPG"), Path.of("b/1.jpg"), Path.of("a/1.tif")), gardes);
    }

    /** Quatre quarts de couleur : rouge, vert, puis bleu, gris. */
    @Test
    void litUnHeic() throws Exception {
        for (String nom : List.of("droite", "dixbits", "tournee")) {
            Path fichier = Files.write(dossier.resolve(nom + "é.HEIC"),
                    FormatsTest.class.getResourceAsStream(nom + ".heic").readAllBytes());
            Photo photo = images.importer(fichier).getFirst();
            boolean tournee = nom.equals("tournee");
            assertEquals(tournee ? 64 : 128, photo.largeur(), nom);
            assertEquals(tournee ? 128 : 64, photo.hauteur(), nom);
            assertEquals(nom.equals("dixbits"), photo.fine(), nom);
            // Un quart de tour à droite amène le bas gauche (bleu) en haut à gauche.
            int[][] attendus = tournee ? new int[][]{{40, 40, 200}, {200, 40, 40}, {128, 128, 128}, {40, 180, 40}}
                    : new int[][]{{200, 40, 40}, {40, 180, 40}, {40, 40, 200}, {128, 128, 128}};
            try (Mat image = ImageService.en8Bits(images.charger(photo)); UByteIndexer p = image.createIndexer()) {
                for (int q = 0; q < 4; q++)
                    for (int c = 0; c < 3; c++)
                        assertEquals(attendus[q][c], p.get(image.rows() * (1 + 2 * (q / 2)) / 4,
                                image.cols() * (1 + 2 * (q % 2)) / 4, 2 - c), 6, nom + " quart " + q + " canal " + c);
            }
            byte[] entier = Files.readAllBytes(fichier);
            Files.write(fichier, Arrays.copyOf(entier, entier.length * 3 / 4));
            assertThrows(IOException.class, () -> images.importer(fichier), nom + " tronqué");
        }
    }
}
