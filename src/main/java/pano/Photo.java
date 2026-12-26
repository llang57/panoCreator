package pano;

import javafx.scene.image.Image;
import org.bytedeco.opencv.opencv_core.Mat;

import java.nio.file.Path;

/**
 * Photo importée : seule une version réduite reste en mémoire, l'original est relu à l'export.
 *
 * @param largeur dimensions de l'original, une fois remis à l'endroit
 */
record Photo(Path fichier, Mat reduite, Image vignette, int largeur, int hauteur) {
}
