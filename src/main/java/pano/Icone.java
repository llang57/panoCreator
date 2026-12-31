package pano;

import java.util.List;
import java.util.stream.Stream;

import javafx.collections.ListChangeListener;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.stage.Stage;
import javafx.stage.Window;

/** Icône du programme, dessinée dans {@code icone/*.svg}. */
final class Icone {

    /** Plusieurs tailles : le système choisit la plus proche, et le petit dessin est simplifié pour rester lisible. */
    private static final List<Image> TAILLES = Stream.of(16, 32, 48, 256)
            .map(t -> new Image(Icone.class.getResource("icone-" + t + ".png").toExternalForm())).toList();

    private Icone() { }

    /** À chaque fenêtre qui s'ouvre, messages compris : JavaFX ne transmet pas l'icône de la fenêtre principale. */
    static void poserPartout() {
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) c.getAddedSubList().forEach(Icone::poser);
        });
    }

    private static void poser(Window fenetre) {
        if (fenetre instanceof Stage s && s.getIcons().isEmpty()) s.getIcons().setAll(TAILLES);
    }

    /** Icône affichée dans une fenêtre, à la taille voulue. */
    static ImageView vue(double cote) {
        ImageView vue = new ImageView(TAILLES.getLast());
        vue.setFitWidth(cote);
        vue.setFitHeight(cote);
        vue.setSmooth(true);
        return vue;
    }
}
