package pano;

import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.stage.Stage;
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
            new Stage().setScene(new Scene(vue, 1100, 720));
            return new MainController(vue, images, new PanoramaStitcher());
        });
        try {
            surFenetre(() -> {
                controleur.importer(List.of(a, b));
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);

            // Ces photos n'ont pas d'EXIF : la question est posée sans empêcher l'aperçu.
            surFenetre(() -> {
                FenetreObjectifs question = controleur.fenetreObjectifs;
                assertTrue(question.isShowing());
                var ligne = question.lignes.getFirst();
                ligne.reponse.setValue(FenetreObjectifs.Reponse.CLASSIQUE);
                ligne.focale.setText("trente");
                question.valider.fire();
                assertTrue(question.isShowing(), "une focale illisible est signalée");
                ligne.focale.setText("28,5 mm");
                ligne.capteur.setValue(FenetreObjectifs.Capteur.APSC);
                assertEquals(42.75, ligne.lire().equivalente(), 1e-6);
                question.valider.fire();
                assertFalse(question.isShowing());
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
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

            // Projection du panorama : l'image change, et ne se fait plus passer pour une vue 360°.
            Path plane = dossier.resolve("plane.jpg");
            assertNotNull(ImageService.lireChamp(sortie));
            surFenetre(() -> {
                assertEquals(ProjectionSortie.POUR_PANORAMA, vue.projection.getItems());
                vue.projection.setValue(ProjectionSortie.PLANE);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertEquals(ProjectionSortie.PLANE, surFenetre(vue.projection::getValue), surFenetre(vue.statut::getText));
            surFenetre(() -> {
                controleur.exporter(plane);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertTrue(Files.exists(plane), surFenetre(vue.statut::getText));
            assertNull(ImageService.lireChamp(plane));

            // Le curseur suit la projection, et l'image obtenue suit le curseur.
            surFenetre(() -> {
                assertFalse(vue.reglageProjection.isVisible(), "vue trop étroite pour en régler la largeur");
                vue.projection.setValue(ProjectionSortie.PANINI);
                assertTrue(vue.reglageProjection.isVisible());
                assertEquals(100, vue.reglage.getValue());
                vue.reglage.setValue(150);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertEquals(150, surFenetre(vue.reglage::getValue), 1e-9);

            // Fenêtre d'enregistrement : limites, format et taille se retrouvent dans le fichier.
            Path decoupee = dossier.resolve("decoupee.png");
            Enregistrement choix = surFenetre(() -> {
                vue.enregistrer.fire();
                FenetreEnregistrement f = controleur.fenetreEnregistrement;
                f.gauche.getValueFactory().setValue(25.0);
                f.droite.getValueFactory().setValue(25.0);
                f.haut.getValueFactory().setValue(90.0);
                f.bas.getValueFactory().setValue(50.0);
                assertEquals(0, f.bas.getValue(), "les bords ne se croisent pas");
                f.haut.getValueFactory().setValue(0.0);
                f.format.setValue(Enregistrement.Format.PNG);
                f.taille.setValue(Enregistrement.Taille.LIBRE);
                f.largeur.setText("beaucoup");
                assertNull(f.lire());
                f.largeur.setText("120 px");           // moins que la zone gardée, dont la taille varie selon le système
                f.hide();
                return f.lire();
            });
            assertEquals(new Enregistrement.Limites(0.25, 0, 0.75, 1), choix.limites());
            surFenetre(() -> {
                controleur.exporter(decoupee, choix);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertTrue(Files.exists(decoupee), surFenetre(vue.statut::getText));
            assertEquals(120, images.charger(decoupee).cols());

            surFenetre(() -> {
                controleur.visualiser(sortie);
                return null;
            });
            attendre(() -> controleur.visionneuse.vue.isVisible(), vue);
            assertTrue(surFenetre(() -> {
                var ecran = controleur.visionneuse.vue.snapshot(null, null);
                int rgb = ecran.getPixelReader().getArgb((int) ecran.getWidth() / 2, (int) ecran.getHeight() / 2);
                controleur.visionneuse.hide();
                return (rgb & 0xFFFFFF) != 0;
            }), "le centre du panorama est affiché");

            // Points automatiques : l'échantillon montré couvre toute la zone, sans répéter un point.
            surFenetre(() -> {
                List<FenetrePoints.Automatique> tous = java.util.stream.IntStream.range(0, 900).mapToObj(i -> {
                    double[] p = i < 800 ? new double[]{0.001 * (i % 20), 0.001 * (i / 20)} : new double[]{(i - 800) / 100.0, 0.4};
                    return new FenetrePoints.Automatique(p, p, 0);
                }).toList();
                var montres = FenetrePoints.repartir(tous, 20);
                assertEquals(20, new java.util.HashSet<>(montres).size());
                assertTrue(montres.stream().filter(p -> p.a()[1] == 0.4).count() >= 15);
                assertEquals(3, FenetrePoints.repartir(tous.subList(0, 3), 20).size());
                return null;
            });

            FenetreAide aide = surFenetre(() -> new FenetreAide(null, adresse -> { }));
            attendre(() -> aide.page.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED, vue);
            assertEquals(9, surFenetre(() -> aide.page.getEngine().executeScript(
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
