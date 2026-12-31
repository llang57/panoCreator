package pano;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.xmp.XmpDirectory;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.indexer.UByteIndexer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Size;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgcodecs.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/** Lecture, écriture et conversion des images. */
class ImageService {

    /** Extensions de tous les fichiers lus, en minuscules et sans point. */
    static final List<String> EXTENSIONS = Stream.concat(
            Stream.of("jpg", "jpeg", "png", "tif", "tiff", "bmp", "webp", "insp"), Stream.concat(LecteurHeic.EXTENSIONS.stream(), LecteurRaw.EXTENSIONS.stream())).toList();

    private static final int[] BALISES_OPTIQUE = {ExifIFD0Directory.TAG_MODEL, ExifSubIFDDirectory.TAG_LENS_MODEL,
            ExifSubIFDDirectory.TAG_FOCAL_LENGTH, ExifSubIFDDirectory.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH,
            ExifSubIFDDirectory.TAG_DIGITAL_ZOOM_RATIO};
    private static final int COTE_APERCU = 1600;
    private static final int COTE_VIGNETTE = 180;
    /** Suffit à un écran 4K sauf en fort zoom, pour environ 180 Mo. */
    private static final int COTE_VISIONNEUSE = 8192;

    /** Extension en minuscules, sans point ; vide s'il n'y en a pas. */
    static String extension(Path fichier) {
        String nom = fichier.getFileName().toString();
        int point = nom.lastIndexOf('.');
        return point < 0 ? "" : nom.substring(point + 1).toLowerCase(Locale.ROOT);
    }

    /** Vrai si l'extension est celle d'un RAW. */
    static boolean estRaw(Path fichier) {
        return LecteurRaw.EXTENSIONS.contains(extension(fichier));
    }

    /** Une photo, ou deux pour un fichier « double fisheye ». */
    List<Photo> importer(Path fichier) throws IOException {
        boolean raw = estRaw(fichier);
        try (Mat image = raw ? LecteurRaw.lire(fichier, true) : charger(fichier); Mat temoin = reduire8(image, COTE_APERCU)) {
            int[] taille = raw ? LecteurRaw.taille(fichier) : new int[]{image.cols(), image.rows()};
            if (!estDoubleFisheye(temoin)) return List.of(preparer(fichier, Photo.Partie.ENTIERE, image, taille));
            List<Photo> moities = new ArrayList<>();
            for (Photo.Partie partie : List.of(Photo.Partie.GAUCHE, Photo.Partie.DROITE))
                try (Mat moitie = extraire(image, partie)) {
                    moities.add(preparer(fichier, partie, moitie, new int[]{taille[0] / 2, taille[1]}));
                }
            return moities;
        }
    }

    private Photo preparer(Path fichier, Photo.Partie partie, Mat image, int[] taille) {
        Mat reduite = reduire8(image, COTE_APERCU);
        try (Mat vignette = reduire(reduite, COTE_VIGNETTE)) {
            return new Photo(fichier, partie, reglage(fichier),
                    partie == Photo.Partie.ENTIERE ? indice(fichier, taille) : IndiceObjectif.INCONNU, reduite, versImage(vignette),
                    image.depth() != CV_8U, taille[0], taille[1]);
        }
    }

    private Mat reduire8(Mat image, int cote) {
        try (Mat reduite = reduire(image, cote)) {
            return en8Bits(reduite);
        }
    }

    /** Copie en 8 bits par couleur. */
    static Mat en8Bits(Mat image) {
        Mat resultat = new Mat();
        image.convertTo(resultat, CV_8U, image.depth() == CV_8U ? 1 : 255.0 / 65535, 0);
        return resultat;
    }

    /** Ce qui distingue deux optiques : appareil, objectif, focale et zoom numérique. */
    private static String reglage(Path fichier) {
        try {
            if (estRaw(fichier)) return LecteurRaw.reglage(fichier);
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

    private static IndiceObjectif indice(Path fichier, int[] taille) {
        try {
            return IndiceObjectif.lire(ImageMetadataReader.readMetadata(fichier.toFile()), taille[0], taille[1]);
        } catch (ImageProcessingException | IOException | RuntimeException e) {
            return IndiceObjectif.INCONNU;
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
            throw new IOException(t("La photo a changé depuis son ajout : {0}", photo.fichier()));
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

    /** Image en couleurs, 8 ou 16 bits selon le fichier. Lue par octets, car imread échoue sur certains chemins accentués. */
    Mat charger(Path fichier) throws IOException {
        if (estRaw(fichier)) return LecteurRaw.lire(fichier, false);
        if (LecteurHeic.EXTENSIONS.contains(extension(fichier))) return LecteurHeic.lire(fichier);
        byte[] octets = Files.readAllBytes(fichier);
        if (octets.length == 0) throw new IOException(t("Fichier vide : {0}", fichier));
        try (Mat tampon = new Mat(octets)) {
            Mat image = imdecode(tampon, IMREAD_COLOR | IMREAD_ANYDEPTH);
            if (image == null || image.empty()) throw new IOException(t("Image illisible : {0}", fichier));
            if (image.depth() == CV_8U) {
                ProfilCouleur.versSrvb(image, octets);
                return image;
            }
            double echelle = switch (image.depth()) {
                case CV_16U -> extension(fichier).startsWith("tif") && maximum(image) <= 4095 ? 65535 / 4095.0 : 1;
                case CV_32F, CV_64F -> 65535;     // nombres à virgule, de 0 à 1
                default -> throw new IOException(t("Profondeur de couleur non prise en charge : {0}", fichier));
            };
            if (image.depth() != CV_16U || echelle != 1) image.convertTo(image, CV_16U, echelle, 0);
            ProfilCouleur.versSrvb(image, octets);
            return image;
        }
    }

    /** Sert à reconnaître les valeurs 12 bits rangées telles quelles dans un fichier 16 bits. */
    private static double maximum(Mat image) {
        try (Mat plat = image.reshape(1); DoublePointer min = new DoublePointer(1); DoublePointer max = new DoublePointer(1)) {
            minMaxLoc(plat, min, max, null, null, null);
            return max.get();
        }
    }

    /** Le TIFF et le PNG gardent les 16 bits ; le JPEG n'en a que 8. */
    void enregistrer(Mat image, Path fichier) throws IOException {
        enregistrer(image, null, Enregistrement.parDefaut(Enregistrement.Format.de(fichier)), fichier);
    }

    /**
     * Seuls le format, la qualité et la compression sont lus dans {@code choix} : l'image est déjà découpée et réduite.
     *
     * @param champ inscrit dans un JPEG, null s'il est inconnu ou sans objet
     */
    void enregistrer(Mat image, Champ champ, Enregistrement choix, Path fichier) throws IOException {
        enregistrer(image, champ, Prise.INCONNUE, choix, fichier);
    }

    /** Champ visuel en clair, faute de balise EXIF prévue pour cela ; null s'il est inconnu. */
    static String description(Champ champ) {
        return champ == null ? null : String.format(Locale.ROOT, "Champ visuel : %.1f x %.1f degres", champ.horizontal(), champ.vertical());
    }

    /** @param prise informations à inscrire dans le fichier */
    void enregistrer(Mat image, Champ champ, Prise prise, Enregistrement choix, Path fichier) throws IOException {
        String description = description(champ);
        if (choix.format() == Enregistrement.Format.JPEG) enregistrerJpeg(image, champ, prise.exif(description), choix.qualite(), fichier);
        else {
            boolean png = choix.format() == Enregistrement.Format.PNG;
            try (BytePointer tampon = new BytePointer();
                 IntPointer options = new IntPointer(png ? IMWRITE_PNG_COMPRESSION : IMWRITE_TIFF_COMPRESSION,
                         png ? choix.compression().png : choix.compression().tiff)) {
                if (!imencode(png ? ".png" : ".tif", image, tampon, options)) throw new IOException(t("L'image n'a pas pu être encodée."));
                try (FileChannel sortie = FileChannel.open(fichier, StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                    ByteBuffer octets = tampon.asByteBuffer();
                    if (png) {                              // juste après la signature et l'en-tête
                        ByteBuffer[] parties = {octets.slice(0, 33), ByteBuffer.wrap(prise.pourPng(description)), octets.slice(33, octets.limit() - 33)};
                        for (ByteBuffer partie : parties) while (partie.hasRemaining()) sortie.write(partie);
                    } else while (octets.hasRemaining()) sortie.write(octets);
                }
                if (!png) prise.completerTiff(fichier, description);
            }
        }
    }

    /** JPEG portant son champ visuel, s'il est connu, en XMP « Photo Sphere » de Google, pour les visionneuses 360°. */
    private void enregistrerJpeg(Mat image, Champ champ, byte[] tiff, int qualite, Path fichier) throws IOException {
        byte[] jpeg = encoderJpeg(image, qualite);
        List<byte[]> segments = segments(champ, image.cols(), image.rows(), tiff);
        int position = finEnTete(jpeg);
        ByteBuffer sortie = ByteBuffer.allocate(jpeg.length + segments.stream().mapToInt(s -> s.length + 4).sum());
        sortie.put(jpeg, 0, position);
        for (byte[] segment : segments)
            sortie.putShort((short) 0xFFE1).putShort((short) (segment.length + 2)).put(segment);
        sortie.put(jpeg, position, jpeg.length - position);
        Files.write(fichier, sortie.array());
    }

    /** Informations inscrites en tête d'un JPEG de cette taille : l'EXIF, puis le champ visuel s'il est connu. */
    static List<byte[]> segments(Champ champ, int largeur, int hauteur, byte[] tiff) {
        List<byte[]> segments = new ArrayList<>();
        segments.add(ByteBuffer.allocate(6 + tiff.length).put("Exif\0\0".getBytes(StandardCharsets.US_ASCII)).put(tiff).array());
        if (champ != null) segments.add(("http://ns.adobe.com/xap/1.0/\0" + """
                <x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about="" xmlns:GPano="http://ns.google.com/photos/1.0/panorama/"
                GPano:ProjectionType="equirectangular" GPano:UsePanoramaViewer="True"
                GPano:FullPanoWidthPixels="%d" GPano:FullPanoHeightPixels="%d"
                GPano:CroppedAreaImageWidthPixels="%d" GPano:CroppedAreaImageHeightPixels="%d"
                GPano:CroppedAreaLeftPixels="%d" GPano:CroppedAreaTopPixels="%d"/></rdf:RDF></x:xmpmeta>
                """.formatted(champ.total(), champ.total() / 2, largeur, hauteur, champ.gauche(), champ.haut()))
                .getBytes(StandardCharsets.UTF_8));
        return segments;
    }

    /** Fin du marqueur de début et de l'en-tête JFIF d'un JPEG, où se placent les informations. */
    static int finEnTete(byte[] jpeg) {
        return (jpeg[2] & 0xFF) == 0xFF && (jpeg[3] & 0xFF) == 0xE0 ? 4 + ((jpeg[4] & 0xFF) << 8 | jpeg[5] & 0xFF) : 2;
    }

    private byte[] encoderJpeg(Mat image, int qualite) throws IOException {
        if (Math.max(image.cols(), image.rows()) > 65_500)
            throw new IOException(t("Panorama trop grand pour le format JPEG : choisissez PNG ou TIFF."));

        try (Mat image8 = en8Bits(image); BytePointer tampon = new BytePointer();
             IntPointer options = new IntPointer(IMWRITE_JPEG_QUALITY, qualite)) {
            if (!imencode(".jpg", image8, tampon, options))
                throw new IOException(t("L'image n'a pas pu être encodée."));
            byte[] octets = new byte[Math.toIntExact(tampon.limit())];
            tampon.get(octets);
            return octets;
        }
    }

    /** Prépare une image pour la visionneuse. Le champ peut être celui d'une image plus grande. */
    Panorama panorama(Mat image, Champ champ) {
        List<Panorama.Niveau> niveaux = new ArrayList<>();
        int cote = Math.min(COTE_VISIONNEUSE, Math.max(image.cols(), image.rows()));
        for (int k = 0; k < 4 && (k == 0 || cote > 512); k++, cote /= 2)
            try (Mat reduite = reduire8(image, cote)) {
                niveaux.add(niveau(reduite));
            }
        return new Panorama(niveaux, champ);
    }

    /** Pixels d'une image 8 bits, prêts pour la visionneuse. */
    static Panorama.Niveau niveau(Mat image8) {
        try (Mat bgra = new Mat()) {
            cvtColor(image8, bgra, COLOR_BGR2BGRA);
            int[] pixels = new int[bgra.cols() * bgra.rows()];
            bgra.<ByteBuffer>createBuffer().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels);
            return new Panorama.Niveau(bgra.cols(), bgra.rows(), pixels);
        }
    }

    /** Champ visuel inscrit dans le fichier (métadonnées GPano), ou null. */
    static Champ lireChamp(Path fichier) {
        try {
            for (XmpDirectory d : ImageMetadataReader.readMetadata(fichier.toFile()).getDirectoriesOfType(XmpDirectory.class)) {
                Map<String, String> p = d.getXmpProperties();
                if (!p.containsKey("GPano:FullPanoWidthPixels")
                        || !p.getOrDefault("GPano:ProjectionType", "equirectangular").equals("equirectangular")) continue;
                int[] v = Stream.of("FullPanoWidthPixels", "CroppedAreaLeftPixels", "CroppedAreaTopPixels",
                                "CroppedAreaImageWidthPixels", "CroppedAreaImageHeightPixels")
                        .mapToInt(n -> (int) Double.parseDouble(p.get("GPano:" + n))).toArray();
                if (v[0] > 0 && v[1] >= 0 && v[2] >= 0 && v[3] > 0 && v[4] > 0) return new Champ(v[0], v[1], v[2], v[3], v[4]);
            }
        } catch (Exception e) {         // métadonnées absentes, incomplètes ou illisibles
            return null;
        }
        return null;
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

    /** Inverse de {@link #versImage}. */
    Mat depuisImage(Image image) {
        int l = (int) image.getWidth(), h = (int) image.getHeight();
        byte[] pixels = new byte[4 * l * h];
        image.getPixelReader().getPixels(0, 0, l, h, PixelFormat.getByteBgraPreInstance(), pixels, 0, 4 * l);
        Mat bgr = new Mat();
        try (Mat bgra = new Mat(h, l, CV_8UC4)) {
            bgra.<ByteBuffer>createBuffer().put(pixels);
            cvtColor(bgra, bgr, COLOR_BGRA2BGR);
        }
        return bgr;
    }

    /** Copie réduite, à libérer par l'appelant. */
    Mat redimensionner(Mat image, int largeur, int hauteur) {
        Mat reduite = new Mat();
        resize(image, reduite, new Size(largeur, hauteur), 0, 0, INTER_AREA);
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
