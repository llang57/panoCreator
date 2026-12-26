package pano;

import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Parcours complet dans la vraie fenêtre : JavaFX et OpenCV doivent cohabiter sur chaque système. */
class FenetreTest {

    private static <T> T surFenetre(Callable<T> action) throws Exception {
        FutureTask<T> tache = new FutureTask<>(action);
        Platform.runLater(tache);
        return tache.get(30, TimeUnit.SECONDS);
    }

    @Test
    void importeAssembleEtEnregistre(@TempDir Path dossier) throws Exception {
        assumeTrue(!System.getProperty("os.name").equals("Linux") || System.getenv("DISPLAY") != null, "aucun affichage");
        ImageService images = new ImageService();
        Mat scene = PanoramaStitcherTest.scene(1);
        Path a = dossier.resolve("a.png"), b = dossier.resolve("b.png"), sortie = dossier.resolve("panorama.jpg");
        images.enregistrer(new Mat(scene, new Rect(0, 0, 800, 600)).clone(), a);
        images.enregistrer(new Mat(scene, new Rect(400, 0, 800, 600)).clone(), b);

        Platform.setImplicitExit(false);
        Platform.startup(() -> { });
        MainView vue = surFenetre(MainView::new);
        MainController controleur = surFenetre(() -> {
            new Scene(vue, 1100, 720);
            return new MainController(vue, images, new PanoramaStitcher());
        });
        try {
            surFenetre(() -> {
                controleur.importer(List.of(a, b));
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                controleur.exporter(sortie);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertTrue(Files.exists(sortie), surFenetre(vue.statut::getText));
            assertTrue(images.charger(sortie).cols() > 1000);

            FenetreAide aide = surFenetre(() -> new FenetreAide(null, adresse -> { }));
            attendre(() -> aide.page.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED, vue);
            assertEquals(5, surFenetre(() -> aide.page.getEngine().executeScript(
                    "Array.from(document.images).filter(i => i.naturalWidth > 0).length")), "captures affichées");
            assertTrue(APropos.version().matches("\\d+\\.\\d+\\.\\d+.*"), APropos.version());
        } finally {
            controleur.arreter();
        }
    }

    private static void attendre(Callable<Boolean> condition, MainView vue) throws Exception {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (!surFenetre(condition)) {
            if (System.nanoTime() > fin) fail("Trop long : " + surFenetre(vue.statut::getText));
            Thread.sleep(100);
        }
    }
}
