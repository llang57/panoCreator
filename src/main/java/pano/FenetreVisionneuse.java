package pano;

import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.nio.file.Path;
import java.util.function.Consumer;

/** Fenêtre où l'on regarde un panorama comme si l'on y était. */
class FenetreVisionneuse extends Stage {

    private static final String AIDE = "Glissez pour regarder autour de vous, tournez la molette pour zoomer.";

    /** @param remarque avertissement à afficher, vide en général */
    record Contenu(Panorama panorama, String remarque) {
    }

    final VuePanorama vue = new VuePanorama();
    final Label message = new Label();
    private final Label conseil = new Label(AIDE);
    private Task<Contenu> attendue;

    /** @param ouvrir appelé quand l'utilisateur dépose un fichier dans la fenêtre */
    FenetreVisionneuse(Window parent, Consumer<Path> ouvrir) {
        initOwner(parent);
        Button pleinEcran = new Button("Plein écran");
        pleinEcran.setFocusTraversable(false);
        pleinEcran.setOnAction(e -> setFullScreen(!isFullScreen()));
        fullScreenProperty().addListener((o, avant, plein) -> pleinEcran.setText(plein ? "Quitter le plein écran" : "Plein écran"));
        HBox bas = new HBox(16, conseil, pleinEcran);
        bas.setAlignment(Pos.CENTER);
        bas.setMaxSize(HBox.USE_PREF_SIZE, HBox.USE_PREF_SIZE);
        bas.getStyleClass().add("legende");
        bas.setPickOnBounds(false);
        StackPane.setAlignment(bas, Pos.BOTTOM_CENTER);
        message.getStyleClass().add("attente");
        message.setWrapText(true);
        message.setMouseTransparent(true);

        StackPane racine = new StackPane(vue, message, bas);
        racine.getStyleClass().add("visionneuse");
        vue.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) setFullScreen(!isFullScreen());
        });
        racine.setOnDragOver(e -> {
            if (e.getDragboard().getFiles().size() == 1) e.acceptTransferModes(TransferMode.COPY);
            e.consume();
        });
        racine.setOnDragDropped(e -> {
            e.setDropCompleted(true);
            ouvrir.accept(e.getDragboard().getFiles().getFirst().toPath());
            e.consume();
        });

        Scene scene = new Scene(racine, 1100, 680);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F11), pleinEcran::fire);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ESCAPE), () -> {
            if (!isFullScreen()) hide();
        });
        setFullScreenExitHint("Appuyez sur Échap pour quitter le plein écran.");
        setMinWidth(420);
        setMinHeight(300);
        setScene(scene);
    }

    /** Affiche le résultat de la tâche dès qu'il est prêt ; une demande plus récente la remplace. */
    void attendre(String titre, Task<Contenu> tache) {
        attendue = tache;
        setTitle(titre);
        vue.setVisible(false);
        message.setText("Préparation de la vue…");
        conseil.setText(AIDE);
        tache.setOnSucceeded(e -> {
            if (attendue != tache || !isShowing()) return;
            Contenu c = tache.getValue();
            message.setText("");
            conseil.setText(c.remarque().isEmpty() ? AIDE : c.remarque());
            vue.setVisible(true);
            vue.montrer(c.panorama());
            vue.requestFocus();
        });
        tache.setOnFailed(e -> {
            Throwable erreur = tache.getException();
            erreur.printStackTrace();
            if (attendue == tache) message.setText(switch (erreur) {
                case StitchException s -> s.getMessage();
                case OutOfMemoryError m -> "Mémoire insuffisante pour afficher ce panorama.";
                default -> "Impossible d'afficher ce panorama : le fichier est illisible ou n'est pas une image.";
            });
        });
        show();
        toFront();
    }
}
