package pano;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.icc.IccDirectory;
import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avcodec.AVPacketSideData;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.avformat.AVStreamGroup;
import org.bytedeco.ffmpeg.avformat.AVStreamGroupTileGrid;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.swscale.SwsContext;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

import java.io.IOException;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static pano.Langue.t;
import static org.bytedeco.ffmpeg.global.avcodec.*;
import static org.bytedeco.ffmpeg.global.avformat.*;
import static org.bytedeco.ffmpeg.global.avutil.*;
import static org.bytedeco.ffmpeg.global.swscale.*;
import static org.bytedeco.opencv.global.opencv_core.*;

/**
 * Lit les photos HEIC / HEIF avec FFmpeg. L'image y est souvent découpée en tuiles, à recomposer
 * puis à remettre à l'endroit. Renvoie 8 bits par couleur, ou 16 si le fichier en a plus de 8.
 */
final class LecteurHeic {

    /** Extensions lues. */
    static final List<String> EXTENSIONS = List.of("heic", "heif", "hif");

    /** Lumière linéaire, dans l'ordre bleu, vert, rouge. */
    private static final float[][] P3_VERS_SRVB = {
            {1.0982736f, -0.0786361f, -0.0196376f}, {0, 1.0420571f, -0.0420570f}, {0, -0.2249402f, 1.2249402f}};

    /** Image à recomposer : tuiles {x, y} par numéro de flux, dans un canevas dont on garde un cadre. */
    private record Plan(Map<Integer, int[]> tuiles, int largeur, int hauteur, Rect cadre, IntPointer matrice) {
    }

    private LecteurHeic() {
    }

    /** Lit l'image principale, remise dans le bon sens. À libérer par l'appelant. */
    static Mat lire(Path fichier) throws IOException {
        av_log_set_level(AV_LOG_FATAL);
        AVFormatContext contexte = new AVFormatContext(null);
        try (BytePointer nom = new BytePointer("file:" + fichier.toAbsolutePath(), StandardCharsets.UTF_8)) {
            if (avformat_open_input(contexte, nom, null, (AVDictionary) null) < 0) throw illisible(fichier);
            Plan plan = planifier(contexte, fichier);
            Mat canevas = decoder(contexte, plan, fichier);
            Rect c = plan.cadre;
            boolean valable = c.x() >= 0 && c.y() >= 0 && c.width() > 0 && c.height() > 0
                    && c.x() + c.width() <= canevas.cols() && c.y() + c.height() <= canevas.rows();
            try (Mat utile = valable ? new Mat(canevas, c) : canevas) {
                Mat image = redresser(utile, plan.matrice);
                if (estDisplayP3(fichier)) versSrvb(image);
                return image;
            }
        } finally {
            avformat_close_input(contexte);
        }
    }

    private static IOException illisible(Path fichier) {
        return new IOException(t("HEIC illisible ou non pris en charge : {0}", fichier));
    }

    /** Choisit l'image principale : le fichier contient aussi des miniatures, des cartes de profondeur… */
    private static Plan planifier(AVFormatContext contexte, Path fichier) throws IOException {
        AVStreamGroupTileGrid grille = null;
        AVStreamGroup groupe = null;
        for (int g = 0; g < contexte.nb_stream_groups(); g++) {
            AVStreamGroup candidat = contexte.stream_groups(g);
            if (candidat.type() != AV_STREAM_GROUP_PARAMS_TILE_GRID) continue;
            if (groupe == null || principal(candidat.disposition()) && !principal(groupe.disposition())) {
                groupe = candidat;
                grille = candidat.params_tile_grid();
            }
        }
        AVStream seul = null;
        for (int s = 0; s < contexte.nb_streams(); s++) {
            AVStream flux = contexte.streams(s);
            if (flux.codecpar().codec_type() != AVMEDIA_TYPE_VIDEO || (flux.disposition() & AV_DISPOSITION_DEPENDENT) != 0) continue;
            if (seul == null || principal(flux.disposition()) && !principal(seul.disposition())) seul = flux;
        }
        if (grille != null && (principal(groupe.disposition()) || seul == null || !principal(seul.disposition()))) {
            Map<Integer, int[]> tuiles = new HashMap<>();
            for (int t = 0; t < grille.nb_tiles(); t++)
                tuiles.put(groupe.streams(grille.offsets_idx(t)).index(),
                        new int[]{grille.offsets_horizontal(t), grille.offsets_vertical(t)});
            return new Plan(tuiles, grille.coded_width(), grille.coded_height(),
                    new Rect(grille.horizontal_offset(), grille.vertical_offset(), grille.width(), grille.height()),
                    matrice(grille.coded_side_data(), grille.nb_coded_side_data()));
        }
        if (seul == null) throw illisible(fichier);
        return new Plan(Map.of(seul.index(), new int[]{0, 0}), 0, 0,
                new Rect(0, 0, seul.codecpar().width(), seul.codecpar().height()),
                matrice(seul.codecpar().coded_side_data(), seul.codecpar().nb_coded_side_data()));
    }

    private static boolean principal(int disposition) {
        return (disposition & AV_DISPOSITION_DEFAULT) != 0;
    }

    private static IntPointer matrice(AVPacketSideData donnees, int nombre) {
        if (nombre == 0) return null;
        AVPacketSideData trouvee = av_packet_side_data_get(donnees, nombre, AV_PKT_DATA_DISPLAYMATRIX);
        return trouvee == null || trouvee.isNull() ? null : new IntPointer(trouvee.data());
    }

    private static Mat decoder(AVFormatContext contexte, Plan plan, Path fichier) throws IOException {
        Mat canevas = null;
        int posees = 0;
        AVPacket paquet = av_packet_alloc();
        AVFrame image = av_frame_alloc();
        try {
            while (posees < plan.tuiles.size() && av_read_frame(contexte, paquet) >= 0) {
                int[] position = plan.tuiles.get(paquet.stream_index());
                if (position != null) {
                    AVStream flux = contexte.streams(paquet.stream_index());
                    decoderTuile(flux, paquet, image, fichier);
                    completerCouleurs(image, flux);
                    if (canevas == null) {
                        int l = plan.largeur == 0 ? image.width() : plan.largeur, h = plan.hauteur == 0 ? image.height() : plan.hauteur;
                        if ((long) l * h > 1L << 29) throw new IOException(t("Image trop grande : {0}", fichier));
                        boolean fine = av_pix_fmt_desc_get(image.format()).comp(0).depth() > 8;
                        canevas = new Mat(h, l, fine ? CV_16UC3 : CV_8UC3);
                    }
                    poser(image, canevas, position, fichier);
                    posees++;
                }
                av_packet_unref(paquet);
                av_frame_unref(image);
            }
        } finally {
            av_packet_free(paquet);
            av_frame_free(image);
        }
        if (canevas == null || posees < plan.tuiles.size()) throw illisible(fichier);
        return canevas;
    }

    private static void decoderTuile(AVStream flux, AVPacket paquet, AVFrame image, Path fichier) throws IOException {
        AVCodec codec = avcodec_find_decoder(flux.codecpar().codec_id());
        if (codec == null) throw illisible(fichier);
        AVCodecContext decodeur = avcodec_alloc_context3(codec);
        try {
            decodeur.err_recognition(AV_EF_EXPLODE);          // une image abîmée est refusée, pas affichée à moitié
            decodeur.thread_type(AVCodecContext.FF_THREAD_SLICE);
            if (avcodec_parameters_to_context(decodeur, flux.codecpar()) < 0
                    || avcodec_open2(decodeur, codec, (AVDictionary) null) < 0
                    || avcodec_send_packet(decodeur, paquet) < 0
                    || avcodec_send_packet(decodeur, null) < 0
                    || avcodec_receive_frame(decodeur, image) < 0) throw illisible(fichier);
        } finally {
            avcodec_free_context(decodeur);
        }
    }

    /** Les indications du fichier priment sur celles du flux compressé (norme HEIF). */
    private static void completerCouleurs(AVFrame image, AVStream flux) {
        int plage = flux.codecpar().color_range(), espace = flux.codecpar().color_space();
        if (plage != AVCOL_RANGE_UNSPECIFIED) image.color_range(plage);
        if (espace != AVCOL_SPC_UNSPECIFIED) image.colorspace(espace);
    }

    /** Convertit la tuile en BGR directement à sa place dans le canevas. */
    private static void poser(AVFrame image, Mat canevas, int[] position, Path fichier) throws IOException {
        int l = image.width(), h = image.height();
        if (position[0] < 0 || position[1] < 0 || position[0] + l > canevas.cols() || position[1] + h > canevas.rows())
            throw illisible(fichier);
        boolean fine = canevas.depth() == CV_16U;
        SwsContext conversion = sws_getContext(l, h, image.format(), l, h, fine ? AV_PIX_FMT_BGR48LE : AV_PIX_FMT_BGR24,
                SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT, null, null, (DoublePointer) null);
        if (conversion == null) throw illisible(fichier);
        // À défaut d'indication, les photos HEIC utilisent la matrice BT.601.
        int matrice = image.colorspace() == AVCOL_SPC_UNSPECIFIED ? AVCOL_SPC_SMPTE170M : image.colorspace();
        IntPointer coefficients = sws_getCoefficients(matrice);
        try (Pointer depart = canevas.ptr(position[1], position[0]);
             PointerPointer<Pointer> sortie = new PointerPointer<>(4);
             IntPointer pas = new IntPointer((int) canevas.step(), 0, 0, 0)) {
            for (int k = 0; k < 4; k++) sortie.put(k, k == 0 ? depart : null);
            sws_setColorspaceDetails(conversion, coefficients, image.color_range() == AVCOL_RANGE_MPEG ? 0 : 1,
                    coefficients, 1, 0, 1 << 16, 1 << 16);
            if (sws_scale(conversion, image.data(), image.linesize(), 0, h, sortie, pas) != h) throw illisible(fichier);
        } finally {
            sws_freeContext(conversion);
        }
    }

    /** Couleurs des iPhone, plus étendues que le sRVB : lues telles quelles, elles paraîtraient ternes. */
    private static boolean estDisplayP3(Path fichier) {
        try {
            for (IccDirectory icc : ImageMetadataReader.readMetadata(fichier.toFile()).getDirectoriesOfType(IccDirectory.class)) {
                String nom = icc.getDescription(IccDirectory.TAG_TAG_desc);
                if (nom != null && nom.contains("Display P3")) return true;
            }
        } catch (ImageProcessingException | IOException | RuntimeException e) {
            // profil illisible : les couleurs sont gardées telles quelles
        }
        return false;
    }

    private static void versSrvb(Mat image) {
        boolean fine = image.depth() == CV_16U;
        int max = fine ? 65535 : 255, l = 3 * image.cols();
        float[] lineaire = new float[max + 1];
        for (int k = 0; k <= max; k++) {
            double v = k / (double) max;
            lineaire[k] = (float) (v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
        }
        int[] code = new int[65536];
        for (int k = 0; k < code.length; k++) {
            double v = k / 65535.0;
            code[k] = (int) Math.round(max * (v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055));
        }
        Buffer pixels = image.createBuffer();             // image continue : elle vient d'être copiée
        IntStream.range(0, image.rows()).parallel().forEach(y -> {
            byte[] octets = new byte[fine ? 0 : l];
            short[] mots = new short[fine ? l : 0];
            if (fine) ((ShortBuffer) pixels).get(y * l, mots);
            else ((ByteBuffer) pixels).get(y * l, octets);
            float[] p = new float[3];
            for (int x = 0; x < l; x += 3) {
                for (int c = 0; c < 3; c++) p[c] = lineaire[fine ? mots[x + c] & 0xFFFF : octets[x + c] & 0xFF];
                for (int c = 0; c < 3; c++) {
                    float[] m = P3_VERS_SRVB[c];
                    int v = code[(int) (65535 * Math.clamp(m[0] * p[0] + m[1] * p[1] + m[2] * p[2], 0f, 1f) + 0.5f)];
                    if (fine) mots[x + c] = (short) v;
                    else octets[x + c] = (byte) v;
                }
            }
            if (fine) ((ShortBuffer) pixels).put(y * l, mots);
            else ((ByteBuffer) pixels).put(y * l, octets);
        });
    }

    /** Applique la rotation et le miroir de la prise de vue, toujours par quarts de tour. */
    private static Mat redresser(Mat image, IntPointer m) {
        Mat droite = image.clone();
        if (m == null) return droite;
        // Le point (x, y) va en (a·x + c·y, b·x + d·y).
        int a = m.get(0), b = m.get(1), c = m.get(3), d = m.get(4);
        boolean echange = Math.abs(b) > Math.abs(a);
        if (echange) transpose(droite, droite);
        boolean miroirX = (echange ? c : a) < 0, miroirY = (echange ? b : d) < 0;
        if (miroirX || miroirY) flip(droite, droite, miroirX && miroirY ? -1 : miroirX ? 1 : 0);
        return droite;
    }
}
