package pano;

import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.ShortPointer;
import org.bytedeco.opencv.opencv_core.Mat;

import java.util.Arrays;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.CV_16U;

/**
 * Retouche des couleurs de l'image finie, de -1 à 1 par réglage. Chaque pixel est traité seul : l'effet est le même sur
 * l'aperçu et sur l'image enregistrée.
 */
record Couleurs(double luminosite, double contraste, double chaleur, double saturation) {

    static final Couleurs NEUTRE = new Couleurs(0, 0, 0, 0);

    private static final float ROUGE = 0.299f, VERT = 0.587f, BLEU = 0.114f;

    /** Vrai si les couleurs ne changent pas. */
    boolean neutre() {
        return equals(NEUTRE);
    }

    /** Courbe d'un canal, de 0 à 1 ; {@code gain} vient de la chaleur. Noir et blanc restent en place, sauf sans contraste. */
    private double courbe(double v, double gain) {
        v = Math.pow(Math.min(1, v * gain), Math.pow(2, -luminosite));
        return contraste >= 0 ? v + contraste * (v * v * (3 - 2 * v) - v) : v - 0.6 * contraste * (0.5 - v);
    }

    /** Tables des canaux bleu, vert, rouge, pour des valeurs de 0 à {@code max}. */
    private float[][] tables(int max) {
        double r = Math.pow(2, 0.3 * chaleur), b = 1 / r, gris = ROUGE * r + VERT + BLEU * b;   // un gris garde sa luminosité
        double[] gains = {b / gris, 1 / gris, r / gris};
        float[][] t = new float[3][max + 1];
        for (int c = 0; c < 3; c++)
            for (int v = 0; v <= max; v++) t[c][v] = (float) (max * courbe((double) v / max, gains[c]));
        return t;
    }

    /** Modifie sur place une image de 8 ou 16 bits par couleur, ou une partie d'image. */
    void appliquer(Mat image) {
        if (neutre()) return;
        boolean profond = image.depth() == CV_16U;
        int max = profond ? 65535 : 255, n = 3 * image.cols();
        float[][] t = tables(max);
        float s = (float) (1 + saturation);
        IntStream.range(0, image.rows()).parallel().forEach(y -> {
            float[] p = new float[3];
            try (BytePointer debut = image.ptr(y)) {
                if (profond) try (ShortPointer ligne = new ShortPointer(debut)) {
                    short[] v = new short[n];
                    ligne.get(v);
                    for (int i = 0; i < n; i += 3) {
                        for (int c = 0; c < 3; c++) p[c] = t[c][v[i + c] & 0xFFFF];
                        saturer(p, s, max);
                        for (int c = 0; c < 3; c++) v[i + c] = (short) (int) p[c];
                    }
                    ligne.put(v);
                }
                else {
                    byte[] v = new byte[n];
                    debut.get(v);
                    for (int i = 0; i < n; i += 3) {
                        for (int c = 0; c < 3; c++) p[c] = t[c][v[i + c] & 0xFF];
                        saturer(p, s, max);
                        for (int c = 0; c < 3; c++) v[i + c] = (byte) (int) p[c];
                    }
                    debut.put(v);
                }
            }
        });
    }

    /** Écarte chaque couleur du gris de même clarté, puis arrondit : les valeurs rendues sont prêtes à tronquer. */
    private static void saturer(float[] p, float s, int max) {
        float gris = BLEU * p[0] + VERT * p[1] + ROUGE * p[2];
        for (int c = 0; c < 3; c++) p[c] = Math.clamp(gris + s * (p[c] - gris) + 0.5f, 0, max);
    }

    /** Modifie sur place des pixels 0xAARRGGBB. */
    int[] appliquer(int[] pixels) {
        if (neutre()) return pixels;
        float[][] t = tables(255);
        float s = (float) (1 + saturation);
        int bloc = 1 << 14;
        IntStream.range(0, (pixels.length + bloc - 1) / bloc).parallel().forEach(b -> {
            float[] p = new float[3];
            for (int i = b * bloc, fin = Math.min(pixels.length, i + bloc); i < fin; i++) {
                int v = pixels[i];
                p[0] = t[0][v & 0xFF];
                p[1] = t[1][v >> 8 & 0xFF];
                p[2] = t[2][v >> 16 & 0xFF];
                saturer(p, s, 255);
                pixels[i] = v & 0xFF000000 | (int) p[2] << 16 | (int) p[1] << 8 | (int) p[0];
            }
        });
        return pixels;
    }

    /** Copie retouchée ; la même image si rien n'est à changer. */
    Image appliquer(Image image) {
        if (image == null || neutre()) return image;
        int l = (int) image.getWidth(), h = (int) image.getHeight();
        int[] pixels = new int[l * h];
        image.getPixelReader().getPixels(0, 0, l, h, PixelFormat.getIntArgbInstance(), pixels, 0, l);
        WritableImage copie = new WritableImage(l, h);
        copie.getPixelWriter().setPixels(0, 0, l, h, PixelFormat.getIntArgbInstance(), appliquer(pixels), 0, l);
        return copie;
    }

    /** Relit quatre réglages, ramenés entre -1 et 1. */
    static Couleurs de(double[] v) {
        double[] b = Arrays.stream(v).map(x -> Math.clamp(x, -1, 1)).toArray();
        return new Couleurs(b[0], b[1], b[2], b[3]);
    }
}
