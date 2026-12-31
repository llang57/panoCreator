package pano;

import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.libraw.LibRaw;
import org.bytedeco.libraw.libraw_output_params_t;
import org.bytedeco.libraw.libraw_processed_image_t;
import org.bytedeco.opencv.opencv_core.Mat;

import java.io.IOException;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.CV_16UC;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Développe les fichiers RAW en 16 bits sRVB. Les réglages sont les mêmes pour toutes les photos, sans
 * correction automatique : c'est indispensable pour raccorder les vues et fusionner les expositions.
 */
final class LecteurRaw {

    /** Extensions lues. */
    static final List<String> EXTENSIONS = List.of("cr2", "cr3", "crw", "nef", "nrw", "arw", "sr2", "srf", "dng", "raf",
            "orf", "rw2", "rwl", "pef", "srw", "3fr", "erf", "kdc", "mrw", "iiq");

    private static final short[] COURBE = courbe();

    static {
        BibliothequesNatives.dependancesLibRaw();
    }

    private LecteurRaw() {
    }

    /** @param rapide demi-définition, suffisante pour l'aperçu et bien plus rapide */
    static Mat lire(Path fichier, boolean rapide) throws IOException {
        try (BytePointer octets = new BytePointer(Files.readAllBytes(fichier)); LibRaw raw = new LibRaw()) {
            ouvrir(raw, octets, fichier);
            libraw_output_params_t p = raw.imgdata().params();
            p.output_bps(16);
            p.output_color(1);                    // sRVB
            p.gamm(0, 1);                         // linéaire : la courbe est appliquée ensuite
            p.gamm(1, 1);
            p.use_camera_wb(1);
            p.no_auto_bright(1);
            p.half_size(rapide ? 1 : 0);
            verifier(raw.unpack(), fichier);
            verifier(raw.dcraw_process(), fichier);
            int[] erreur = new int[1];
            libraw_processed_image_t image = raw.dcraw_make_mem_image(erreur);
            if (image == null || image.isNull()) throw new IOException(t("RAW illisible : {0}", fichier));
            try (Mat rvb = new Mat(image.height(), image.width(), CV_16UC(image.colors()), image.data())) {
                Mat bgr = new Mat();
                cvtColor(rvb, bgr, image.colors() == 1 ? COLOR_GRAY2BGR : COLOR_RGB2BGR);
                appliquerCourbe(bgr);
                return bgr;
            } finally {
                LibRaw.dcraw_clear_mem(image);
                raw.recycle();
            }
        }
    }

    /** Largeur et hauteur de l'image développée en pleine définition, sans la développer. */
    static int[] taille(Path fichier) throws IOException {
        try (BytePointer octets = new BytePointer(Files.readAllBytes(fichier)); LibRaw raw = new LibRaw()) {
            ouvrir(raw, octets, fichier);
            verifier(raw.adjust_sizes_info_only(), fichier);
            return new int[]{raw.imgdata().sizes().iwidth(), raw.imgdata().sizes().iheight()};
        }
    }

    /** Appareil, objectif et focale. */
    static String reglage(Path fichier) throws IOException {
        try (BytePointer octets = new BytePointer(Files.readAllBytes(fichier)); LibRaw raw = new LibRaw()) {
            ouvrir(raw, octets, fichier);
            var donnees = raw.imgdata();
            return donnees.idata().model().getString() + "|" + donnees.lens().Lens().getString() + "|"
                    + donnees.other().focal_len();
        }
    }

    private static void ouvrir(LibRaw raw, BytePointer octets, Path fichier) throws IOException {
        verifier(raw.open_buffer(octets, octets.limit()), fichier);
    }

    private static void verifier(int code, Path fichier) throws IOException {
        if (code < 0) throw new IOException(t("RAW non pris en charge ou abîmé (code {0}) : {1}", code, fichier));
    }

    /**
     * Du linéaire au sRVB, en éclaircissant d'un diaphragme comme le fait un appareil pour ses JPEG ;
     * les tons clairs sont comprimés, jamais écrêtés.
     */
    private static short[] courbe() {
        short[] c = new short[65536];
        for (int k = 0; k < c.length; k++) {
            double x = k / 65535.0, y = 2 * x / (1 + x);
            y = y <= 0.0031308 ? 12.92 * y : 1.055 * Math.pow(y, 1 / 2.4) - 0.055;
            c[k] = (short) Math.round(65535 * y);
        }
        return c;
    }

    private static void appliquerCourbe(Mat image) {
        ShortBuffer pixels = image.createBuffer();        // image continue : elle vient d'être créée
        int l = 3 * image.cols();
        IntStream.range(0, image.rows()).parallel().forEach(y -> {
            short[] ligne = new short[l];
            pixels.get(y * l, ligne);
            for (int x = 0; x < l; x++) ligne[x] = COURBE[ligne[x] & 0xFFFF];
            pixels.put(y * l, ligne);
        });
    }
}
