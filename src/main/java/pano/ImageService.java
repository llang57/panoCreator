package pano;

import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Size;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.bytedeco.opencv.global.opencv_imgcodecs.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/** Lecture, écriture et conversion des images. */
class ImageService {

    static final List<String> EXTENSIONS = List.of("jpg", "jpeg", "png", "tif", "tiff", "bmp", "webp");

    private static final int COTE_APERCU = 1600;
    private static final int COTE_VIGNETTE = 180;

    static String extension(Path fichier) {
        String nom = fichier.getFileName().toString();
        int point = nom.lastIndexOf('.');
        return point < 0 ? "" : nom.substring(point + 1).toLowerCase(Locale.ROOT);
    }

    Photo importer(Path fichier) throws IOException {
        try (Mat pleine = charger(fichier)) {
            Mat reduite = reduire(pleine, COTE_APERCU);
            try (Mat vignette = reduire(reduite, COTE_VIGNETTE)) {
                return new Photo(fichier, reduite, versImage(vignette), pleine.cols(), pleine.rows());
            }
        }
    }

    /** Lit par octets, car imread peut échouer sur les chemins accentués sous Windows. */
    Mat charger(Path fichier) throws IOException {
        byte[] octets = Files.readAllBytes(fichier);
        if (octets.length == 0) throw new IOException("Fichier vide : " + fichier);
        try (Mat tampon = new Mat(octets)) {
            Mat image = imdecode(tampon, IMREAD_COLOR);
            if (image == null || image.empty()) throw new IOException("Image illisible : " + fichier);
            return image;
        }
    }

    void enregistrer(Mat image, Path fichier) throws IOException {
        Files.write(fichier, encoder(image, fichier));
    }

    /** JPEG reconnu comme photo 360° par les visionneuses (métadonnées « Photo Sphere » de Google). */
    void enregistrerSphere(Mat image, Path fichier) throws IOException {
        byte[] jpeg = encoder(image, fichier);
        byte[] xmp = ("http://ns.adobe.com/xap/1.0/\0" + """
                <x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about="" xmlns:GPano="http://ns.google.com/photos/1.0/panorama/"
                GPano:ProjectionType="equirectangular" GPano:UsePanoramaViewer="True"
                GPano:FullPanoWidthPixels="%1$d" GPano:FullPanoHeightPixels="%2$d"
                GPano:CroppedAreaImageWidthPixels="%1$d" GPano:CroppedAreaImageHeightPixels="%2$d"
                GPano:CroppedAreaLeftPixels="0" GPano:CroppedAreaTopPixels="0"/></rdf:RDF></x:xmpmeta>
                """.formatted(image.cols(), image.rows())).getBytes(StandardCharsets.UTF_8);
        // Segment APP1 placé après le marqueur de début et l'en-tête JFIF.
        int position = 2;
        if ((jpeg[2] & 0xFF) == 0xFF && (jpeg[3] & 0xFF) == 0xE0)
            position += 2 + ((jpeg[4] & 0xFF) << 8 | jpeg[5] & 0xFF);
        ByteBuffer sortie = ByteBuffer.allocate(jpeg.length + xmp.length + 4);
        sortie.put(jpeg, 0, position).putShort((short) 0xFFE1).putShort((short) (xmp.length + 2)).put(xmp)
                .put(jpeg, position, jpeg.length - position);
        Files.write(fichier, sortie.array());
    }

    private byte[] encoder(Mat image, Path fichier) throws IOException {
        boolean png = extension(fichier).equals("png");
        if (!png && Math.max(image.cols(), image.rows()) > 65_500)
            throw new IOException("Panorama trop grand pour le format JPEG : choisissez PNG.");

        try (BytePointer tampon = new BytePointer();
             IntPointer options = png ? new IntPointer(0L) : new IntPointer(IMWRITE_JPEG_QUALITY, 95)) {
            if (!imencode(png ? ".png" : ".jpg", image, tampon, options))
                throw new IOException("L'image n'a pas pu être encodée.");
            byte[] octets = new byte[Math.toIntExact(tampon.limit())];
            tampon.get(octets);
            return octets;
        }
    }

    /** Copie réduite dont le plus grand côté ne dépasse pas {@code cote}. */
    Mat reduire(Mat image, int cote) {
        double echelle = (double) cote / Math.max(image.cols(), image.rows());
        if (echelle >= 1) return image.clone();
        Mat reduite = new Mat();
        resize(image, reduite, new Size(Math.max(1, (int) Math.round(image.cols() * echelle)),
                Math.max(1, (int) Math.round(image.rows() * echelle))), 0, 0, INTER_AREA);
        return reduite;
    }

    /** Copie les pixels : l'image JavaFX reste valable après libération de la matrice. */
    Image versImage(Mat bgr) {
        try (Mat bgra = new Mat()) {
            cvtColor(bgr, bgra, COLOR_BGR2BGRA);
            WritableImage image = new WritableImage(bgra.cols(), bgra.rows());
            image.getPixelWriter().setPixels(0, 0, bgra.cols(), bgra.rows(),
                    PixelFormat.getByteBgraPreInstance(), bgra.<ByteBuffer>createBuffer(), (int) bgra.step());
            return image;
        }
    }
}
