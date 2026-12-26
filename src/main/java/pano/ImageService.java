package pano;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Size;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.bytedeco.opencv.global.opencv_imgcodecs.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/** Lecture, écriture et conversion des images. */
class ImageService {

    static final List<String> EXTENSIONS = List.of("jpg", "jpeg", "png", "tif", "tiff", "bmp", "webp", "insp");

    private static final int[] BALISES_OPTIQUE = {ExifIFD0Directory.TAG_MODEL, ExifSubIFDDirectory.TAG_LENS_MODEL,
            ExifSubIFDDirectory.TAG_FOCAL_LENGTH, ExifSubIFDDirectory.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH,
            ExifSubIFDDirectory.TAG_DIGITAL_ZOOM_RATIO};
    private static final int COTE_APERCU = 1600;
    private static final int COTE_VIGNETTE = 180;

    static String extension(Path fichier) {
        String nom = fichier.getFileName().toString();
        int point = nom.lastIndexOf('.');
        return point < 0 ? "" : nom.substring(point + 1).toLowerCase(Locale.ROOT);
    }

    /** Une photo, ou deux pour un fichier « double fisheye ». */
    List<Photo> importer(Path fichier) throws IOException {
        try (Mat pleine = charger(fichier)) {
            if (!estDoubleFisheye(pleine)) return List.of(preparer(fichier, Photo.Partie.ENTIERE, pleine));
            List<Photo> moities = new ArrayList<>();
            for (Photo.Partie partie : List.of(Photo.Partie.GAUCHE, Photo.Partie.DROITE))
                try (Mat moitie = extraire(pleine, partie)) {
                    moities.add(preparer(fichier, partie, moitie));
                }
            return moities;
        }
    }

    private Photo preparer(Path fichier, Photo.Partie partie, Mat pleine) {
        Mat reduite = reduire(pleine, COTE_APERCU);
        try (Mat vignette = reduire(reduite, COTE_VIGNETTE)) {
            return new Photo(fichier, partie, reglage(fichier), reduite, versImage(vignette), pleine.cols(), pleine.rows());
        }
    }

    /** Ce qui distingue deux optiques : appareil, objectif, focale et zoom numérique. */
    private static String reglage(Path fichier) {
        try {
            Metadata lues = ImageMetadataReader.readMetadata(fichier.toFile());
            StringBuilder texte = new StringBuilder();
            for (Directory d : lues.getDirectories())
                if (d instanceof ExifIFD0Directory || d instanceof ExifSubIFDDirectory)
                    for (int balise : BALISES_OPTIQUE)
                        if (d.containsTag(balise)) texte.append(d.getString(balise).strip()).append('|');
            return texte.toString();
        } catch (ImageProcessingException | IOException | RuntimeException e) {
            return "";                        // sans métadonnées, seules les dimensions distinguent les optiques
        }
    }

    /** Relit une photo importée en pleine résolution. */
    Mat charger(Photo photo) throws IOException {
        Mat pleine = charger(photo.fichier());
        Mat image = pleine;
        if (photo.partie() != Photo.Partie.ENTIERE) {
            image = extraire(pleine, photo.partie());
            pleine.close();
        }
        if (image.cols() != photo.largeur() || image.rows() != photo.hauteur())
            throw new IOException("La photo a changé depuis son ajout : " + photo.fichier());
        return image;
    }

    private static Mat extraire(Mat pleine, Photo.Partie partie) {
        int l = pleine.cols() / 2;
        try (Mat vue = new Mat(pleine, new Rect(partie == Photo.Partie.GAUCHE ? 0 : l, 0, l, pleine.rows()))) {
            return vue.clone();
        }
    }

    /** Deux disques image côte à côte : format 2:1, coins de chaque moitié noirs et disques éclairés. */
    static boolean estDoubleFisheye(Mat image) {
        double h = image.rows(), l = image.cols() / 2.0;
        if (Math.abs(l / h - 1) > 0.05) return false;
        int coins = 0, coinsNoirs = 0, points = 0, eclaires = 0;
        try (UByteIndexer pixels = image.createIndexer()) {
            for (int moitie = 0; moitie < 2; moitie++)
                for (int k = 0; k < 360; k += 3)
                    for (double r = 0.05; r < 0.7; r += 0.03) {
                        double a = Math.toRadians(k);
                        int x = (int) (moitie * l + l / 2 + r * h * Math.cos(a)), y = (int) (h / 2 + r * h * Math.sin(a));
                        if (x < moitie * l || x >= (moitie + 1) * l || y < 0 || y >= h) continue;
                        boolean noir = pixels.get(y, x, 0) + pixels.get(y, x, 1) + pixels.get(y, x, 2) <= 60;
                        if (r > 0.58) {
                            coins++;
                            if (noir) coinsNoirs++;
                        } else if (r < 0.4) {
                            points++;
                            if (!noir) eclaires++;
                        }
                    }
        }
        return coinsNoirs > 0.97 * coins && eclaires > 0.5 * points;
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
