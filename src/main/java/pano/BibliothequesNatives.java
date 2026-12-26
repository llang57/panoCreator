package pano;

import org.bytedeco.ffmpeg.global.avformat;
import org.bytedeco.javacpp.Loader;
import org.bytedeco.libraw.LibRaw;
import org.bytedeco.opencv.opencv_stitching.MultiBandBlender;
import org.bytedeco.opencv.opencv_stitching.Stitcher;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Particularités de chargement des bibliothèques natives sous Linux et macOS. */
final class BibliothequesNatives {

    private BibliothequesNatives() {
    }

    /**
     * À appeler avant d'utiliser opencv_stitching. JavaCPP charge avec lui opencv_highgui, dont rien ne dépend ici mais
     * qui, sous Linux, amène GTK 2 : le programme s'arrête, car JavaFX utilise GTK 3. Il est donc déclaré déjà chargé.
     */
    static void sansFenetresOpenCv() {
        if (!System.getProperty("os.name").equals("Linux")) return;
        try {
            var champ = Loader.class.getDeclaredField("loadedLibraries");
            champ.setAccessible(true);
            @SuppressWarnings("unchecked")
            var chargees = (Map<String, String>) champ.get(null);
            for (String nom : List.of("opencv_highgui@.414", "jniopencv_highgui")) chargees.putIfAbsent(nom, nom);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Version de JavaCPP inattendue", e);
        }
    }

    /**
     * À appeler avant d'utiliser LibRaw : sur Mac Intel, elle dépend de deux bibliothèques qu'elle ne fournit pas.
     * L'exécutable les contient ; en développement, elles viennent de {@code brew install jpeg-turbo jasper}.
     */
    static void dependancesLibRaw() {
        if (!System.getProperty("os.name").startsWith("Mac")) return;
        try {
            Path dossier = Path.of(BibliothequesNatives.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            for (String nom : List.of("libjpeg.8.dylib", "libjasper.7.dylib")) {
                Path fichier = dossier.resolve(nom);
                if (Files.exists(fichier)) System.load(fichier.toString());
            }
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Charge tout ce dont le programme a besoin ; lève une erreur s'il manque quelque chose. */
    static void verifier() {
        sansFenetresOpenCv();
        dependancesLibRaw();
        Stitcher.create(Stitcher.PANORAMA).close();
        new MultiBandBlender().close();
        System.out.println("OpenCV, LibRaw " + LibRaw.version().getString() + ", FFmpeg "
                + avformat.avformat_version() + " : bibliothèques natives chargées.");
    }
}
