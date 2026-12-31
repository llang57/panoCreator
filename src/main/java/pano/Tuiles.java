package pano;

import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgcodecs.IMWRITE_JPEG_QUALITY;
import static org.bytedeco.opencv.global.opencv_imgcodecs.imencode;
import static org.bytedeco.opencv.global.opencv_imgproc.INTER_AREA;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;
import static pano.Langue.t;

/**
 * Page web qui ne charge que ce qu'elle montre : l'image est découpée en petits carrés, à plusieurs échelles. Le niveau 0 tient
 * dans un seul carré, chaque niveau est deux fois plus grand que le précédent.
 */
final class Tuiles {

    static final int COTE = 512;
    private static final int QUALITE = 86;

    private final Path dossier;
    private final AtomicInteger ecrites = new AtomicInteger();

    private Tuiles(Path dossier) {
        this.dossier = dossier;
    }

    /** Nombre de niveaux au-dessus du premier pour une image de cette taille. */
    static int niveaux(int largeur, int hauteur) {
        int n = 0;
        for (long cote = Math.max(largeur, hauteur); cote > COTE; cote = (cote + 1) / 2) n++;
        return n;
    }

    /** Écrit les carrés, dans un dossier par niveau, et renvoie leur nombre. */
    static int ecrire(GrandeImage image, Path dossier) throws IOException {
        Tuiles t = new Tuiles(dossier);
        int l = image.largeur(), h = image.hauteur(), n = niveaux(l, h);
        for (int k = 0; k <= n; k++) Files.createDirectories(dossier.resolve(String.valueOf(k)));
        try (Niveau fin = t.new Niveau(n)) {
            for (int y = 0; y < h; y += image.hauteurBande()) {
                int lignes = Math.min(image.hauteurBande(), h - y);
                try (Mat bande = image.bande(y, lignes); Mat huit = ImageService.en8Bits(bande)) {
                    fin.recevoir(huit, y + lignes >= h);
                }
            }
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return t.ecrites.get();
    }

    /** Reçoit une échelle de l'image ligne après ligne, l'écrit par rangées de carrés et passe la moitié de la taille au niveau au-dessous. */
    private final class Niveau implements AutoCloseable {
        private final int numero;
        private final Niveau dessous;
        private Mat attente = new Mat();
        private int rangee;

        Niveau(int numero) {
            this.numero = numero;
            this.dessous = numero == 0 ? null : new Niveau(numero - 1);
        }

        void recevoir(Mat lignes, boolean derniere) {
            Mat tout = new Mat();
            if (attente.empty()) lignes.copyTo(tout);
            else vconcat(attente, lignes, tout);
            attente.close();
            attente = new Mat();
            try (tout) {
                int y = 0, h = tout.rows();
                while (h - y >= COTE || derniere && y < h) {
                    int prises = Math.min(COTE, h - y);
                    try (Mat bande = tout.rowRange(y, y + prises)) {
                        ecrire(bande);
                        y += prises;
                        if (dessous != null) try (Mat moitie = moitie(bande)) {
                            dessous.recevoir(moitie, derniere && y == h);
                        }
                    }
                }
                if (y < h) try (Mat reste = tout.rowRange(y, h)) {
                    reste.copyTo(attente);
                }
            }
        }

        private void ecrire(Mat bande) {
            int r = rangee++;
            IntStream.range(0, (bande.cols() + COTE - 1) / COTE).parallel().forEach(c -> {
                try (Rect place = new Rect(c * COTE, 0, Math.min(COTE, bande.cols() - c * COTE), bande.rows()); Mat carre = new Mat(bande, place);
                     BytePointer tampon = new BytePointer(); IntPointer options = new IntPointer(IMWRITE_JPEG_QUALITY, QUALITE)) {
                    if (!imencode(".jpg", carre, tampon, options)) throw new IOException(t("L'image n'a pas pu être encodée."));
                    byte[] octets = new byte[Math.toIntExact(tampon.limit())];
                    tampon.get(octets);
                    Files.write(dossier.resolve(String.valueOf(numero)).resolve(r + "_" + c + ".jpg"), octets);
                    ecrites.incrementAndGet();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }

        @Override
        public void close() {
            attente.close();
            if (dessous != null) dessous.close();
        }
    }

    /** Image deux fois plus petite ; une dernière ligne ou colonne impaire est répétée. */
    private static Mat moitie(Mat image) {
        Mat sortie = new Mat();
        try (PointerScope memoire = new PointerScope()) {
            Mat paire = image;
            if (image.cols() % 2 + image.rows() % 2 > 0) {
                paire = new Mat();
                copyMakeBorder(image, paire, 0, image.rows() % 2, 0, image.cols() % 2, BORDER_REPLICATE, Scalar.BLACK);
            }
            resize(paire, sortie, new Size(paire.cols() / 2, paire.rows() / 2), 0, 0, INTER_AREA);
        }
        return sortie;
    }

    /**
     * Écrit la page qui montre ces carrés.
     *
     * @param nomDossier dossier des carrés, à côté de la page
     * @param tour       vrai si le bord droit de l'image rejoint le gauche
     */
    static void page(Path page, String titre, String nomDossier, int largeur, int hauteur, boolean tour) throws IOException {
        String modele;
        try (InputStream flux = Tuiles.class.getResourceAsStream("page-tuiles.html")) {
            modele = new String(flux.readAllBytes(), StandardCharsets.UTF_8);
        }
        Files.writeString(page, PageWeb.traduire(modele).replace("@TITRE@", PageWeb.echapper(titre))
                .replace("@DOSSIER@", URLEncoder.encode(nomDossier, StandardCharsets.UTF_8).replace("+", "%20"))
                .replace("@IMAGE@", "[%d, %d, %d, %d, %b]".formatted(largeur, hauteur, COTE, niveaux(largeur, hauteur), tour)));
    }
}
