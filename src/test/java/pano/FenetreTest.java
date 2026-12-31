package pano;

import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.event.EventType;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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

            // Tourner à la souris, puis annuler et rétablir.
            surFenetre(() -> {
                vue.tourner.fire();
                double l = vue.apercu.getWidth(), h = vue.apercu.getHeight();
                souris(vue.apercu, MouseEvent.MOUSE_PRESSED, l / 2, h / 2);
                souris(vue.apercu, MouseEvent.MOUSE_DRAGGED, l / 2 + 15, h / 2 + 2);
                assertFalse(vue.enregistrer.isDisabled(), "rien n'est recalculé pendant le geste");
                souris(vue.apercu, MouseEvent.MOUSE_RELEASED, l / 2 + 20, h / 2 + 2);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                assertFalse(vue.orientationNeutre.isDisabled());
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                vue.annuler.fire();                    // la rotation
                assertTrue(vue.enregistrer.isDisabled());
                assertEquals(150, vue.reglage.getValue(), 1e-9);
                vue.annuler.fire();                    // Panini et son effet, choisis d'un même geste
                assertEquals(ProjectionSortie.PLANE, vue.projection.getValue());
                vue.retablir.fire();
                vue.retablir.fire();
                assertEquals(ProjectionSortie.PANINI, vue.projection.getValue());
                assertEquals(150, vue.reglage.getValue(), 1e-9);
                assertTrue(vue.retablir.isDisable(), "tout est rétabli");
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertFalse(surFenetre(vue.retablir::isDisable), "un recalcul n'est pas un changement");
            surFenetre(() -> {
                vue.retablir.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            // Mur suivi à la souris : le panorama se penche, et l'annulation le remet.
            surFenetre(() -> {
                vue.tourner.setSelected(true);
                vue.suivre.fire();
                assertFalse(vue.tourner.isSelected(), "un seul outil à la fois");
                double l = vue.apercu.getWidth(), h = vue.apercu.getHeight();
                souris(vue.apercu, MouseEvent.MOUSE_PRESSED, l / 2, h / 2 - 30);
                souris(vue.apercu, MouseEvent.MOUSE_DRAGGED, l / 2 + 4, h / 2);
                souris(vue.apercu, MouseEvent.MOUSE_RELEASED, l / 2 + 8, h / 2 + 30);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertTrue(vue.statut.getText().contains("deuxième"), vue.statut.getText());
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);

            // Couleurs : visibles tout de suite, sans recalcul, jusque dans le fichier, et annulables.
            Path grise = dossier.resolve("grise.png");
            surFenetre(() -> {
                vue.suivre.setSelected(false);
                vue.couleurs.fire();
                int avant = milieu(vue);
                controleur.fenetreCouleurs.saturation.setValue(-100);
                assertFalse(vue.enregistrer.isDisabled(), "rien à recalculer");
                assertTrue(gris(milieu(vue)) && !gris(avant), Integer.toHexString(avant));
                controleur.exporter(grise);
                assertTrue(vue.couleurs.isDisable());
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            try (Mat image = images.charger(grise)) {
                var p = image.ptr(image.rows() / 2, image.cols() / 2);
                assertTrue(p.get(0) == p.get(1) && p.get(1) == p.get(2));
            }
            surFenetre(() -> {
                vue.annuler.fire();
                assertFalse(vue.enregistrer.isDisabled(), "annuler une couleur ne recalcule rien");
                assertEquals(0, controleur.fenetreCouleurs.saturation.getValue());
                assertFalse(gris(milieu(vue)));
                controleur.fenetreCouleurs.hide();
                return null;
            });
            // Défaut entouré à la souris, recopié d'ailleurs, puis retiré.
            Path retouchee = dossier.resolve("retouchee.png");
            int[] intacte = surFenetre(() -> pixels(vue));
            surFenetre(() -> {
                assertTrue(vue.orientation.isVisible());
                vue.centrer.fire();
                assertTrue(vue.centrer.isSelected());
                vue.effacer.fire();
                assertTrue(vue.effacer.isSelected() && !vue.centrer.isSelected(), "un seul outil à la fois");
                assertTrue(vue.recouvrement.isVisible() && !vue.orientation.isVisible());
                assertTrue(vue.ailleurs.isDisabled());
                entourer(vue.apercu, vue.apercu.getWidth() / 2, vue.apercu.getHeight() / 2, 25);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            int[] premiere = surFenetre(() -> {
                assertFalse(vue.statut.getText().contains("entourés"), vue.statut.getText());
                int[] m = pixels(vue);
                vue.ailleurs.fire();
                return m;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertFalse(Arrays.equals(premiere, pixels(vue)));
                controleur.exporter(retouchee);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            // Le morceau copié se déforme aux curseurs, et une seule annulation le remet comme avant.
            int[] droite = surFenetre(() -> {
                assertFalse(vue.deformation.isDisabled());
                int[] p = pixels(vue);
                vue.rotationCopie.setValueChanging(true);
                vue.rotationCopie.setValue(20);
                vue.rotationCopie.setValue(40);
                vue.rotationCopie.setValueChanging(false);
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return p;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertFalse(Arrays.equals(droite, pixels(vue)), "la copie a tourné");
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertArrayEquals(droite, pixels(vue));
                assertEquals(0, vue.rotationCopie.getValue());
                return null;
            });
            assertTrue(Files.exists(retouchee), surFenetre(vue.statut::getText));
            surFenetre(() -> {
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertArrayEquals(premiere, pixels(vue), "le premier essai revient à l'identique");
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertTrue(vue.ailleurs.isDisabled(), "il n'y a plus de retouche");
                assertArrayEquals(intacte, pixels(vue));
                assertFalse(Arrays.equals(intacte, premiere));
                vue.tourner.fire();
                assertTrue(!vue.effacer.isSelected() && vue.orientation.isVisible());
                vue.tourner.fire();
                vue.effacer.fire();
                vue.effacer.fire();
                assertTrue(vue.orientation.isVisible() && !vue.recouvrement.isVisible());
                return null;
            });
            // Une photo retirée revient avec ses réglages.
            surFenetre(() -> {
                vue.vider.fire();
                assertTrue(vue.vider.isDisable());
                vue.annuler.fire();
                assertFalse(vue.vider.isDisable());
                assertEquals(150, vue.reglage.getValue(), 1e-9);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);

            // Masque peint à la souris : l'aperçu est refait, et un trait s'annule.
            surFenetre(() -> {
                vue.masques.fire();
                FenetreMasques f = controleur.fenetreMasques;
                f.getScene().getRoot().layout();
                assertTrue(f.annuler.isDisabled());
                double x = f.vue.getWidth() / 2, y = f.vue.getHeight() / 2;
                souris(f.vue, MouseEvent.MOUSE_PRESSED, x, y);
                souris(f.vue, MouseEvent.MOUSE_DRAGGED, x + 30, y);
                souris(f.vue, MouseEvent.MOUSE_RELEASED, x + 30, y);
                assertFalse(f.annuler.isDisabled());
                assertTrue(vue.enregistrer.isDisabled(), "l'aperçu est recalculé");
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            // Projet : tout ce qui a été choisi revient, même si le dossier a changé de place.
            Path avant = Files.createDirectory(dossier.resolve("été")), apres = dossier.resolve("déplacé");
            for (Path photo : List.of(a, b)) Files.copy(photo, avant.resolve(photo.getFileName()));
            Path fichier = dossier.resolve("essai.pano");
            var apercu = surFenetre(() -> {
                assertTrue(controleur.travailNonEnregistre());
                assertTrue(controleur.enregistrerProjet(fichier));
                assertFalse(controleur.travailNonEnregistre());
                assertEquals("essai", controleur.nomProjet.get());
                return vue.apercu.getImage();
            });
            surFenetre(() -> {
                controleur.importer(List.of(avant.resolve("a.png")));       // le travail en cours change
                return null;
            });
            attendre(() -> !vue.progression.isVisible(), vue);
            surFenetre(() -> {
                assertTrue(controleur.travailNonEnregistre());
                controleur.ouvrirProjet(fichier);
                assertTrue(vue.enregistrerProjet.isDisable());
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertEquals(ProjectionSortie.PANINI, vue.projection.getValue());
                assertEquals(150, vue.reglage.getValue(), 1e-9);
                assertFalse(controleur.travailNonEnregistre(), "rien à enregistrer juste après l'ouverture");
                assertFalse(controleur.fenetreObjectifs.isShowing(), "la question de l'objectif n'est pas reposée");
                var relue = vue.apercu.getImage();
                assertEquals(apercu.getWidth(), relue.getWidth());
                for (int k = 1; k < 10; k++)
                    assertEquals(apercu.getPixelReader().getArgb((int) (k * apercu.getWidth() / 10), (int) (apercu.getHeight() / 2)),
                            relue.getPixelReader().getArgb((int) (k * apercu.getWidth() / 10), (int) (apercu.getHeight() / 2)));
                vue.masques.fire();
                assertFalse(controleur.fenetreMasques.vider.isDisabled(), "le masque est revenu");
                return null;
            });
            // D'autres photos reprennent tous les réglages de ce projet : prises de la même façon, elles donnent la même image.
            surFenetre(() -> {
                vue.vider.fire();
                assertTrue(vue.reprendreReglages.isDisable());
                controleur.importer(List.of(avant.resolve("a.png"), avant.resolve("b.png")));
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            Projet modele = Projet.lire(fichier);
            surFenetre(() -> {
                assertFalse(vue.reprendreReglages.isDisable());
                assertNotEquals(ProjectionSortie.PANINI, vue.projection.getValue());
                controleur.reprendreReglages(modele, true);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertEquals(ProjectionSortie.PANINI, vue.projection.getValue());
                assertEquals(apercu.getWidth(), vue.apercu.getImage().getWidth());
                assertEquals(apercu.getHeight(), vue.apercu.getImage().getHeight());
                assertTrue(controleur.travailNonEnregistre());
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertNotEquals(ProjectionSortie.PANINI, vue.projection.getValue(), "annuler ramène les réglages d'avant");
                controleur.ouvrirProjet(fichier);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            // Une photo a disparu : on le dit, et le fichier d'origine ne sera pas écrasé par mégarde.
            Path incomplet = avant.resolve("incomplet.pano");
            surFenetre(() -> {
                controleur.importer(List.of(avant.resolve("b.png")));
                return null;
            });
            attendre(() -> !vue.progression.isVisible(), vue);
            assertTrue(surFenetre(() -> controleur.enregistrerProjet(incomplet)));
            Files.delete(avant.resolve("b.png"));
            Files.move(avant, apres);
            surFenetre(() -> {
                controleur.ouvrirProjet(apres.resolve("incomplet.pano"));
                return null;
            });
            attendre(() -> !vue.progression.isVisible() && vue.statut.getText().contains("introuvables : b.png."), vue);
            assertEquals("", surFenetre(controleur.nomProjet::get));
            surFenetre(() -> {
                controleur.ouvrirProjet(fichier);
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                vue.masques.fire();
                FenetreMasques f = controleur.fenetreMasques;
                f.vider.fire();
                assertTrue(controleur.travailNonEnregistre());
                f.annuler.fire();
                assertFalse(controleur.travailNonEnregistre(), "annuler ramène à l'état enregistré");
                f.vider.fire();
                assertTrue(f.vider.isDisabled());
                f.hide();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                FenetreMasques f = controleur.fenetreMasques;
                f.annuler.fire();
                assertFalse(f.vider.isDisabled());
                f.vider.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);

            // Traitement par lots : un échec n'arrête pas le suivant, et la fenêtre principale est rendue.
            Path lot = Files.createDirectories(dossier.resolve("lots/bon"));
            for (Path photo : List.of(a, b)) Files.copy(photo, lot.resolve(photo.getFileName()));
            Files.writeString(dossier.resolve("lots/abime.pano"), "rien");
            surFenetre(() -> {
                vue.lots.fire();
                FenetreLots f = controleur.fenetreLots;
                f.ajouter(List.of(dossier.resolve("lots/abime.pano"), dossier.resolve("lots")));
                assertEquals(2, f.travaux.size());
                f.reprendre(dossier.resolve("lots/abime.pano"));
                assertTrue(f.message.getText().contains("abîmé") && f.modele() == null, f.message.getText());
                f.reprendre(fichier);
                assertTrue(f.modele() != null && f.masques.isVisible());
                f.reprendre(null);
                f.lancer.fire();
                assertTrue(vue.enregistrer.isDisabled() && !f.arreter.isDisabled());
                return null;
            });
            attendre(() -> !controleur.fenetreLots.occupeeProperty().get(), vue);
            surFenetre(() -> {
                FenetreLots f = controleur.fenetreLots;
                assertEquals(FenetreLots.Etat.ECHEC, f.travaux.get(0).etat);
                assertTrue(f.travaux.get(0).detail.get().contains("abîmé"), f.travaux.get(0).detail.get());
                assertEquals(FenetreLots.Etat.FAIT, f.travaux.get(1).etat, f.travaux.get(1).detail.get());
                assertTrue(Files.exists(dossier.resolve("lots/bon.jpg")));
                assertFalse(vue.enregistrer.isDisabled());
                f.hide();
                return null;
            });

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
                f.largeur.setText("60 px");            // moins que la zone gardée, dont la taille varie selon le système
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
            assertEquals(60, images.charger(decoupee).cols());

            // Une grille impossible ne peut pas être validée ; la proposition de départ, si.
            surFenetre(() -> {
                vue.grille.fire();
                FenetreGrille f = controleur.fenetreGrille;
                assertFalse(f.valider.isDisabled(), f.resume.getText());
                int bonne = f.colonnes.getValue();
                f.colonnes.getEditor().setText("997");
                assertTrue(f.valider.isDisabled(), f.resume.getText());
                f.colonnes.getEditor().setText(String.valueOf(bonne));
                assertFalse(f.valider.isDisabled(), f.resume.getText());
                f.hide();
                return null;
            });

            // Un long enregistrement peut être arrêté.
            Path arretee = dossier.resolve("arretee.png");
            surFenetre(() -> {
                controleur.exporter(arretee, choix);
                assertTrue(vue.arreter.isVisible());
                vue.arreter.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            assertFalse(vue.arreter.isVisible());
            assertEquals("Enregistrement arrêté.", surFenetre(vue.statut::getText));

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
                    return new FenetrePoints.Automatique(new PointControle("a", p[0], p[1], "b", p[0], p[1]), 0);
                }).toList();
                var montres = FenetrePoints.repartir(tous, 20);
                assertEquals(20, new java.util.HashSet<>(montres).size());
                assertTrue(montres.stream().filter(p -> p.point().va() == 0.4).count() >= 15);
                assertEquals(3, FenetrePoints.repartir(tous.subList(0, 3), 20).size());
                return null;
            });

            // « Supprimer les mauvais » ne détache pas deux photos qui n'auraient plus assez de points.
            surFenetre(() -> {
                Photo photo = controleur.photos().getFirst();
                List<FenetrePoints.Ligne> lignes = new java.util.ArrayList<>();
                for (int i = 0; i < 60; i++) {
                    PointControle p = new PointControle("a", i / 100.0, 0, i < 30 ? "b" : "c", 0, 0);
                    lignes.add(new FenetrePoints.Ligne(p, 0, photo, photo, i % 30 < (i < 30 ? 5 : 25) ? 0.004 : 0.0001, 1));
                }
                lignes.add(new FenetrePoints.Ligne(new PointControle("a", 0, 0, "c", 0, 0), 1, photo, photo, 0.02, 1));
                lignes.add(new FenetrePoints.Ligne(new PointControle("a", 0, 0, "c", 0, 0), 2, photo, photo, 0.002, 1));
                lignes.add(new FenetrePoints.Ligne(new PointControle("a", 0, 0, "c", 0, 0), 3, photo, photo, Double.NaN, 1));
                var mauvais = FenetrePoints.mauvais(lignes);
                assertEquals(6, mauvais.size());
                assertEquals(1, mauvais.stream().filter(FenetrePoints.Ligne::manuel).count());
                return null;
            });

            // Liste des points : triée du pire au meilleur, et un point supprimé ne revient pas.
            surFenetre(() -> {
                vue.points.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled() && !controleur.fenetrePoints.table.getItems().isEmpty(), vue);
            List<FenetrePoints.Ligne> retirees = surFenetre(() -> {
                FenetrePoints f = controleur.fenetrePoints;
                var lignes = f.table.getItems();
                assertTrue(lignes.size() > 20);
                for (int i = 1; i < lignes.size(); i++) assertTrue(lignes.get(i - 1).ecart() >= lignes.get(i).ecart());
                assertTrue(f.retablir.isDisabled());
                f.table.getSelectionModel().selectRange(0, 5);
                List<FenetrePoints.Ligne> lot5 = List.copyOf(f.table.getSelectionModel().getSelectedItems());
                assertEquals(5, lot5.size());
                int avantRetrait = lignes.size();
                f.supprimer.fire();
                assertEquals(avantRetrait - 5, f.table.getItems().size());
                assertTrue(f.supprimer.isDisabled());
                f.appliquer.fire();
                return lot5;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                FenetrePoints f = controleur.fenetrePoints;
                assertTrue(f.table.getItems().size() > 15);
                for (var l : retirees) assertTrue(f.table.getItems().stream().noneMatch(x -> x.point().memeDetail(l.point())));
                f.etendue.setValue(FenetrePoints.Etendue.TOUTES);
                f.table.getSelectionModel().select(3);
                assertEquals(1, f.table.getSelectionModel().getSelectedItems().size(), "montrer un point ne change pas la sélection");
                assertFalse(f.retablir.isDisabled());
                f.hide();
                vue.annuler.fire();
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);
            surFenetre(() -> {
                assertTrue(retirees.stream().allMatch(l -> controleur.fenetrePoints.table.getItems().stream().anyMatch(x -> x.point().memeDetail(l.point()))),
                        "annuler rend les points");
                return null;
            });

            // Photo écartée : plus assez de photos, puis elle revient d'une annulation.
            surFenetre(() -> {
                vue.applyCss();                         // la fenêtre n'est pas montrée : ses vignettes ne sont pas encore construites
                vue.layout();
                var case1 = (javafx.scene.control.CheckBox) vue.lookup(".utilisee");
                assertTrue(case1.isSelected());
                case1.fire();
                assertTrue(vue.enregistrer.isDisabled());
                assertTrue(vue.statut.getText().contains("cochées"), vue.statut.getText());
                vue.annuler.fire();
                vue.applyCss();
                vue.layout();
                assertTrue(((javafx.scene.control.CheckBox) vue.lookup(".utilisee")).isSelected());
                return null;
            });
            attendre(() -> !vue.enregistrer.isDisabled(), vue);

            FenetreAide aide = surFenetre(() -> new FenetreAide(null, adresse -> { }));
            attendre(() -> aide.page.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED, vue);
            assertEquals(14, surFenetre(() -> aide.page.getEngine().executeScript(
                    "Array.from(document.images).filter(i => i.naturalWidth > 0).length")), "captures affichées");
            surFenetre(() -> {
                Icone.poserPartout();
                var boite = APropos.creer(null, adresse -> { });
                boite.show();
                Stage fenetre = (Stage) boite.getDialogPane().getScene().getWindow();
                boolean lisibles = fenetre.getIcons().size() == 4 && fenetre.getIcons().stream().noneMatch(i -> i.isError());
                boite.close();
                assertTrue(lisibles, "icône des fenêtres");
                return null;
            });
            surFenetre(() -> {
                assertEquals("panocreator-tests", System.getProperty("pano.preferences"), "les préférences de l'utilisateur sont à l'abri");
                var principale = vue.getScene().getStylesheets();
                int feuilles = principale.size();
                vue.parametres.fire();
                FenetreParametres reglages = controleur.fenetreParametres;
                reglages.themes.get(Theme.SOMBRE).fire();
                assertEquals(Theme.SOMBRE, Parametres.theme(), "choix gardé pour la prochaine fois");
                assertTrue(reglages.getScene().getStylesheets().getLast().endsWith("sombre.css"), "fenêtre déjà ouverte");
                aide.show();
                assertTrue(aide.getScene().getStylesheets().getLast().endsWith("sombre.css"), "fenêtre ouverte ensuite");
                assertEquals("sombre", aide.page.getEngine().executeScript("document.documentElement.dataset.theme"));
                reglages.themes.get(Theme.CLAIR).fire();
                assertTrue(aide.getScene().getStylesheets().isEmpty());
                assertEquals("clair", aide.page.getEngine().executeScript("document.documentElement.dataset.theme"));
                assertEquals(feuilles, principale.size());
                aide.hide();
                boolean affichee = reglages.aPropos.isSelected();
                reglages.aPropos.fire();
                assertEquals(!affichee, Parametres.aProposAuDemarrage());
                assertFalse(reglages.redemarrage.isVisible());
                reglages.langues.get(Langue.ANGLAIS).fire();
                assertEquals(Langue.ANGLAIS, Parametres.langue());
                assertTrue(reglages.redemarrage.isVisible(), "des photos sont ouvertes : la langue attend le prochain démarrage");
                reglages.langues.get(Langue.FRANCAIS).fire();
                assertFalse(reglages.redemarrage.isVisible());
                reglages.fermer.fire();
                assertFalse(reglages.isShowing());
                return null;
            });
            Langue.appliquer(Langue.ANGLAIS);
            try {
                assertEquals("Save the panorama…", surFenetre(() -> new MainView().enregistrer.getText()));
                FenetreAide help = surFenetre(() -> new FenetreAide(null, adresse -> { }));
                attendre(() -> help.page.getEngine().getLoadWorker().getState() == Worker.State.SUCCEEDED, vue);
                assertEquals("en", surFenetre(() -> help.page.getEngine().executeScript("document.documentElement.lang")));
                assertEquals(14, surFenetre(() -> help.page.getEngine().executeScript(
                        "Array.from(document.images).filter(i => i.naturalWidth > 0 && i.src.includes('/en/')).length")), "captures en anglais");
            } finally {
                Langue.appliquer(Langue.FRANCAIS);
            }
            assertTrue(APropos.version().matches("\\d+\\.\\d+\\.\\d+.*"), APropos.version());
        } finally {
            controleur.arreter();
        }
    }

    private static void entourer(Node cible, double x, double y, double rayon) {
        souris(cible, MouseEvent.MOUSE_PRESSED, x + rayon, y);
        for (int i = 1; i < 30; i++)
            souris(cible, MouseEvent.MOUSE_DRAGGED, x + rayon * Math.cos(i * Math.PI / 15), y + rayon * Math.sin(i * Math.PI / 15));
        souris(cible, MouseEvent.MOUSE_RELEASED, x + rayon, y);
    }

    private static int milieu(MainView vue) {
        var image = vue.apercu.getImage();
        return image.getPixelReader().getArgb((int) image.getWidth() / 2, (int) image.getHeight() / 2);
    }

    private static int[] pixels(MainView vue) {
        var image = vue.apercu.getImage();
        int l = (int) image.getWidth(), h = (int) image.getHeight();
        int[] p = new int[l * h];
        image.getPixelReader().getPixels(0, 0, l, h, javafx.scene.image.PixelFormat.getIntArgbInstance(), p, 0, l);
        return p;
    }

    private static boolean gris(int argb) {
        return (argb & 0xFF) == (argb >> 8 & 0xFF) && (argb & 0xFF) == (argb >> 16 & 0xFF);
    }

    private static void souris(Node cible, EventType<MouseEvent> type, double x, double y) {
        var p = cible.localToScene(x, y);
        cible.fireEvent(new MouseEvent(type, p.getX(), p.getY(), p.getX(), p.getY(), MouseButton.PRIMARY, 1, false, false, false, false,
                true, false, false, false, false, true, null));
    }

    private static void attendre(Callable<Boolean> condition, MainView vue) throws Exception {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (!surFenetre(condition)) {
            if (System.nanoTime() > fin) fail("Trop long : " + surFenetre(vue.statut::getText));
            Thread.sleep(100);
        }
    }
}
