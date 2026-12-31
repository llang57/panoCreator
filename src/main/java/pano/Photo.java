package pano;

import javafx.scene.image.Image;
import org.bytedeco.opencv.opencv_core.Mat;

import java.nio.file.Path;

/**
 * Photo importée : seule une version réduite reste en mémoire, l'original est relu à l'export.
 *
 * @param partie  partie du fichier utilisée ; une caméra 360° met deux photos dans un même fichier
 * @param reglage appareil, objectif et focale d'après les métadonnées ; vide si elles manquent
 * @param indice  objectif d'après les métadonnées
 * @param fine    vrai si le fichier a plus de 8 bits par couleur
 * @param largeur dimensions de l'original, une fois remis à l'endroit
 */
record Photo(Path fichier, Partie partie, String reglage, IndiceObjectif indice, Mat reduite, Image vignette, boolean fine, int largeur, int hauteur) {

    /** Partie du fichier : une caméra 360° met ses deux images dans le même. */
    enum Partie {
        ENTIERE(""), GAUCHE(" (objectif gauche)"), DROITE(" (objectif droit)");

        /** Ajouté au nom de fichier ; en français, car il sert aussi d'identifiant. */
        final String suffixe;

        Partie(String suffixe) {
            this.suffixe = suffixe;
        }
    }

    /** Identifiant unique, y compris entre les deux moitiés d'un même fichier. */
    String id() {
        return id(fichier, partie);
    }

    /** Identifiant d'une photo, gardé dans les projets : il ne dépend pas de la langue. */
    static String id(Path fichier, Partie partie) {
        return fichier + partie.suffixe;
    }

    /** Nom affiché, dans la langue du programme. */
    String nom() {
        return fichier.getFileName() + Langue.t(partie.suffixe);
    }

    /** Deux photos de même signature sont supposées prises avec le même objectif. */
    String optique() {
        return partie + " " + reglage + " " + Math.max(largeur, hauteur) + "x" + Math.min(largeur, hauteur);
    }
}
