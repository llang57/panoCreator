package pano;

import com.drew.lang.Rational;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.junit.jupiter.api.Assertions.*;

class PriseTest {

    private static final Prise PRISE = new Prise("Sony", "Appareil d'été", "16 mm", "2026:07:14 21:30:05", new Rational(1, 125), new Rational(56, 10), 200,
            new double[]{48.5734, -7.7521, 142.5});

    @Test
    void inscritLesInformationsDansChaqueFormat(@TempDir Path dossier) throws Exception {
        ImageService images = new ImageService();
        for (int type : new int[]{CV_8UC3, CV_16UC3})
            for (Enregistrement.Format format : Enregistrement.Format.values()) {
                Mat image = new Mat(60, 101, type, type == CV_8UC3 ? new Scalar(232, 200, 30, 0) : new Scalar(60000, 9000, 300, 0));
                Path fichier = dossier.resolve("é" + type + "." + format.extensions.getFirst());
                images.enregistrer(image, null, PRISE, Enregistrement.parDefaut(format), fichier);
                Prise lue = Prise.lire(fichier);
                assertEquals("Sony", lue.marque(), fichier.toString());
                assertEquals("Appareil d'ete", lue.modele());
                assertEquals("16 mm", lue.objectif());
                assertEquals(PRISE.date(), lue.date());
                assertEquals(1 / 125.0, lue.pose().doubleValue(), 1e-9);
                assertEquals(5.6, lue.ouverture().doubleValue(), 1e-9);
                assertEquals(200, lue.iso());
                assertArrayEquals(PRISE.lieu(), lue.lieu(), 1e-5);
                try (Mat relue = images.charger(fichier)) {              // l'image elle-même n'a pas souffert
                    assertEquals(101, relue.cols());
                    if (format != Enregistrement.Format.JPEG) assertEquals(0, norm(image, relue), 0);
                }
                images.enregistrer(image, null, Prise.INCONNUE, Enregistrement.parDefaut(format), fichier);
                assertNull(Prise.lire(fichier).lieu());
                assertNull(Prise.lire(fichier).date());
            }
    }

    @Test
    void neGardeQueCeQuiEstCommun() {
        Prise autre = new Prise("Sony", "Autre", "16 mm", "2026:07:14 21:29:00", new Rational(1, 60), new Rational(56, 10), 200, new double[]{48.5736, -7.7523, Double.NaN});
        Prise c = Prise.commune(List.of(PRISE, autre));
        assertEquals("Sony", c.marque());
        assertNull(c.modele());
        assertNull(c.pose());
        assertEquals("2026:07:14 21:29:00", c.date());
        assertArrayEquals(new double[]{48.5735, -7.7522, 142.5}, c.lieu(), 1e-9);
        assertNull(Prise.commune(List.of(PRISE, new Prise(null, null, null, null, null, null, null, new double[]{45, 5, 0}))).lieu());
    }

    @Test
    void convertitLesCouleursDUnAutreProfil(@TempDir Path dossier) throws Exception {
        ImageService images = new ImageService();
        Path simple = dossier.resolve("a.jpg"), profil = dossier.resolve("b.jpg"), srvb = dossier.resolve("c.jpg");
        images.enregistrer(new Mat(64, 64, CV_8UC3, Scalar.all(55)), simple);
        avecProfil(simple, ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData(), profil);
        avecProfil(simple, ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData(), srvb);
        assertEquals(55, gris(images, simple), 1);
        assertEquals(55, gris(images, srvb), 1);
        assertEquals(128, gris(images, profil), 2);                      // 55 en lumière linéaire
    }

    private static int gris(ImageService images, Path fichier) throws Exception {
        try (Mat m = images.charger(fichier)) {
            return m.ptr(30, 30).get(1) & 0xFF;
        }
    }

    private static void avecProfil(Path source, byte[] profil, Path destination) throws Exception {
        byte[] jpeg = Files.readAllBytes(source);
        ByteBuffer b = ByteBuffer.allocate(jpeg.length + profil.length + 18).put(jpeg, 0, 2).putShort((short) 0xFFE2)
                .putShort((short) (profil.length + 16)).put("ICC_PROFILE\0".getBytes()).put((byte) 1).put((byte) 1).put(profil).put(jpeg, 2, jpeg.length - 2);
        Files.write(destination, b.array());
    }
}
