package pano;

import org.bytedeco.opencv.opencv_core.Mat;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.awt.image.ColorConvertOp;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferUShort;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.zip.InflaterInputStream;

import static org.bytedeco.opencv.global.opencv_core.CV_16U;

/**
 * Ramène en sRVB les photos qui utilisent un autre espace de couleurs (Adobe RVB, Display P3, ProPhoto) : sans cela
 * elles paraîtraient ternes, et ne s'accorderaient pas avec les autres.
 */
final class ProfilCouleur {

    private static final int LIGNES = 64;
    private static final ICC_Profile SRVB = ICC_Profile.getInstance(ColorSpace.CS_sRGB);

    private ProfilCouleur() {
    }

    /** Convertit l'image sur place, si le fichier dont elle vient annonce un profil qui le demande. */
    static void versSrvb(Mat image, byte[] fichier) {
        try {
            byte[] octets = lire(fichier);
            if (octets == null) return;
            ICC_Profile profil = ICC_Profile.getInstance(octets);
            if (profil.getColorSpaceType() == ColorSpace.TYPE_RGB && !semblable(profil)) convertir(image, profil);
        } catch (RuntimeException | java.io.IOException e) {      // profil abîmé : la photo reste utilisable telle quelle
            System.err.println("Profil de couleur ignoré : " + e);
        }
    }

    private static boolean semblable(ICC_Profile profil) {
        byte[] essai = {(byte) 200, 60, 60, 60, (byte) 200, 60, 60, 60, (byte) 200, (byte) 128, (byte) 128, (byte) 128, 40, 40, 40};
        byte[] sortie = new byte[essai.length];
        operation(profil).filter(raster(essai, 5), raster(sortie, 5));
        return IntStream.range(0, essai.length).allMatch(k -> Math.abs((essai[k] & 0xFF) - (sortie[k] & 0xFF)) <= 2);
    }

    private static ColorConvertOp operation(ICC_Profile profil) {
        return new ColorConvertOp(new ICC_Profile[]{profil, SRVB}, null);
    }

    private static WritableRaster raster(byte[] rvb, int largeur) {
        return Raster.createInterleavedRaster(new DataBufferByte(rvb, rvb.length), largeur, rvb.length / 3 / largeur, 3 * largeur, 3, new int[]{0, 1, 2}, null);
    }

    private static WritableRaster raster(short[] rvb, int largeur) {
        DataBuffer d = new DataBufferUShort(rvb, rvb.length);
        return Raster.createInterleavedRaster(d, largeur, rvb.length / 3 / largeur, 3 * largeur, 3, new int[]{0, 1, 2}, null);
    }

    private static void convertir(Mat image, ICC_Profile profil) {
        int l = image.cols(), h = image.rows();
        boolean profonde = image.depth() == CV_16U;
        ByteBuffer p8 = profonde ? null : image.createBuffer();
        ShortBuffer p16 = profonde ? image.createBuffer() : null;
        IntStream.range(0, (h + LIGNES - 1) / LIGNES).parallel().forEach(t -> {
            int debut = t * LIGNES, n = 3 * l * Math.min(LIGNES, h - debut), place = 3 * l * debut;
            ColorConvertOp operation = operation(profil);
            if (profonde) {
                short[] lus = new short[n], faits = new short[n];
                p16.get(place, lus);
                for (int k = 0; k < n; k += 3) {              // OpenCV range les couleurs dans l'autre sens
                    short s = lus[k];
                    lus[k] = lus[k + 2];
                    lus[k + 2] = s;
                }
                operation.filter(raster(lus, l), raster(faits, l));
                for (int k = 0; k < n; k += 3) {
                    short s = faits[k];
                    faits[k] = faits[k + 2];
                    faits[k + 2] = s;
                }
                p16.put(place, faits);
            } else {
                byte[] lus = new byte[n], faits = new byte[n];
                p8.get(place, lus);
                for (int k = 0; k < n; k += 3) {
                    byte s = lus[k];
                    lus[k] = lus[k + 2];
                    lus[k + 2] = s;
                }
                operation.filter(raster(lus, l), raster(faits, l));
                for (int k = 0; k < n; k += 3) {
                    byte s = faits[k];
                    faits[k] = faits[k + 2];
                    faits[k + 2] = s;
                }
                p8.put(place, faits);
            }
        });
    }

    // ---- Recherche du profil dans le fichier ----

    /** Profil d'un fichier JPEG, PNG, TIFF ou WebP ; null s'il n'y en a pas. */
    static byte[] lire(byte[] f) throws java.io.IOException {
        if (f.length < 16) return null;
        ByteBuffer b = ByteBuffer.wrap(f);
        if ((b.getShort(0) & 0xFFFF) == 0xFFD8) return jpeg(b);
        if (b.getInt(0) == 0x89504E47) return png(b);
        if (b.getInt(0) == 0x52494646 && b.getInt(8) == 0x57454250) return webp(b.order(ByteOrder.LITTLE_ENDIAN));
        if (b.getShort(0) == 0x4949) return tiff(b.order(ByteOrder.LITTLE_ENDIAN));
        if (b.getShort(0) == 0x4D4D) return tiff(b);
        return null;
    }

    private static byte[] jpeg(ByteBuffer b) {
        byte[] titre = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);
        TreeMap<Integer, byte[]> morceaux = new TreeMap<>();
        for (int p = 2; p + 4 <= b.limit(); ) {
            int marqueur = b.getShort(p) & 0xFFFF;
            if (marqueur < 0xFF01 || marqueur == 0xFFDA) break;      // début de l'image proprement dite
            int taille = b.getShort(p + 2) & 0xFFFF;
            if (marqueur == 0xFFE2 && taille > 16 && p + 2 + taille <= b.limit()
                    && Arrays.equals(b.array(), p + 4, p + 16, titre, 0, 12))
                morceaux.put(b.get(p + 16) & 0xFF, Arrays.copyOfRange(b.array(), p + 18, p + 2 + taille));
            p += 2 + taille;
        }
        if (morceaux.isEmpty()) return null;
        ByteArrayOutputStream tout = new ByteArrayOutputStream();
        morceaux.values().forEach(tout::writeBytes);
        return tout.toByteArray();
    }

    private static byte[] png(ByteBuffer b) throws java.io.IOException {
        for (int p = 8; p + 12 <= b.limit(); ) {
            int taille = b.getInt(p), type = b.getInt(p + 4);
            if (taille < 0 || taille > b.limit() - p - 12 || type == 0x49444154) return null;      // IDAT
            if (type == 0x69434350) {                                                             // iCCP
                int nom = p + 8;
                while (b.get(nom) != 0) nom++;
                try (InflaterInputStream i = new InflaterInputStream(new java.io.ByteArrayInputStream(b.array(), nom + 2, p + 8 + taille - nom - 2))) {
                    return i.readAllBytes();
                }
            }
            p += 12 + taille;
        }
        return null;
    }

    private static byte[] webp(ByteBuffer b) {
        for (int p = 12; p + 8 <= b.limit(); ) {
            int taille = b.getInt(p + 4);
            if (taille < 0 || taille > b.limit() - p - 8) return null;
            if (b.getInt(p) == 0x50434349) return Arrays.copyOfRange(b.array(), p + 8, p + 8 + taille);      // ICCP
            p += 8 + taille + (taille & 1);
        }
        return null;
    }

    private static byte[] tiff(ByteBuffer b) {
        if (b.getShort(2) != 42) return null;
        int debut = b.getInt(4);
        if (debut < 8 || debut > b.limit() - 2) return null;
        int n = b.getShort(debut) & 0xFFFF;
        for (int k = 0, p = debut + 2; k < n && p + 12 <= b.limit(); k++, p += 12) {
            if ((b.getShort(p) & 0xFFFF) != 0x8773) continue;
            int taille = b.getInt(p + 4), place = b.getInt(p + 8);
            return taille < 128 || place < 8 || place > b.limit() - taille ? null : Arrays.copyOfRange(b.array(), place, place + taille);
        }
        return null;
    }
}
