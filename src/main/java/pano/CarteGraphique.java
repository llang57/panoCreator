package pano;

import org.bytedeco.opencv.opencv_core.Context;
import org.bytedeco.opencv.opencv_core.Device;
import org.bytedeco.opencv.opencv_core.OpenCLExecutionContext;

import java.util.List;
import java.util.Optional;

import static org.bytedeco.opencv.global.opencv_core.*;

/** Accès à la carte graphique via OpenCL. Une carte dédiée est préférée à la puce intégrée. */
final class CarteGraphique {

    /** Filtres d'OpenCV « plateforme:type:nom », par ordre de préférence ; le dernier accepte toute carte. */
    private static final List<String> PREFERENCES = List.of("NVIDIA:GPU:", "AMD:GPU:", ":GPU:");

    private static OpenCLExecutionContext contexte;
    private static String nom;
    private static boolean cherchee;

    private CarteGraphique() {
    }

    /** Nom de la carte utilisable, ou vide. Le premier appel peut prendre quelques secondes. */
    static synchronized Optional<String> nom() {
        if (!cherchee) {
            cherchee = true;
            try {
                if (haveOpenCL()) chercher();
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                System.err.println("Carte graphique inutilisable : " + e.getMessage());
                contexte = null;
                nom = null;
            }
        }
        return Optional.ofNullable(nom);
    }

    private static void chercher() {
        for (String preference : PREFERENCES) {
            Context c = Context.create(preference);
            if (c == null || c.empty() || c.ndevices() == 0) continue;
            Device carte = c.device(0);
            contexte = OpenCLExecutionContext.create(c, carte);
            nom = carte.name().getString().trim();
            return;
        }
    }

    /** Le réglage d'OpenCV est propre à chaque thread : à appeler depuis celui qui calcule. */
    static void activer(boolean oui) {
        boolean possible = oui && nom().isPresent();
        if (possible) contexte.bind();
        setUseOpenCL(possible);
    }
}
