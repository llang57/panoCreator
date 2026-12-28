package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LotsTest {

    private static final Suivi MUET = (message, fraction) -> { };
    private final ImageService images = new ImageService();

    private void photographier(Path dossier) throws Exception {
        Files.createDirectories(dossier);
        Mat scene = PanoramaStitcherTest.scene(1);
        images.enregistrer(new Mat(scene, new Rect(0, 0, 800, 600)).clone(), dossier.resolve("a.png"));
        images.enregistrer(new Mat(scene, new Rect(400, 0, 800, 600)).clone(), dossier.resolve("b.png"));
    }

    @Test
    void trouveUnPanoramaParDossier(@TempDir Path racine) throws Exception {
        for (String n : List.of("b/1.jpg", "b/2.jpg", "a/1.jpg", "a/2.JPG", "seul/1.jpg", "textes/1.txt", "textes/2.txt", "raw/x.arw", "raw/x.jpg")) {
            Files.createDirectories(racine.resolve(n).getParent());
            Files.createFile(racine.resolve(n));
        }
        assertEquals(List.of(racine.resolve("a"), racine.resolve("b")), Lots.trouver(racine), "un RAW et son JPEG ne font qu'une photo");
        assertEquals(List.of(), Lots.trouver(racine.resolve("seul/1.jpg")));
        assertEquals(List.of(racine.resolve("x.pano")), Lots.trouver(racine.resolve("x.pano")));
    }

    @Test
    void neRemplaceAucunFichier(@TempDir Path racine) throws Exception {
        Path source = Files.createDirectory(racine.resolve("Été 2.0"));
        assertEquals(racine.resolve("Été 2.0.jpg"), Lots.destination(source, Enregistrement.Format.JPEG));
        Files.createFile(racine.resolve("Été 2.0.jpg"));
        assertEquals(racine.resolve("Été 2.0 (2).jpg"), Lots.destination(source, Enregistrement.Format.JPEG));
        assertEquals(racine.resolve("vue.tif"), Lots.destination(racine.resolve("vue.pano"), Enregistrement.Format.TIFF));
    }

    @Test
    void assembleUnDossierEtUnProjet(@TempDir Path racine) throws Exception {
        Path dossier = racine.resolve("salon");
        photographier(dossier);
        Files.writeString(dossier.resolve("abimee.jpg"), "rien");
        Assemblage a = new Assemblage(images, new PanoramaStitcher());
        String message = a.traiter(dossier, Enregistrement.Format.PNG, false, MUET);
        assertTrue(message.contains("abimee.jpg"), message);
        assertTrue(images.charger(racine.resolve("salon.png")).cols() > 1000);

        // Le projet impose sa projection et son format.
        List<Photo> photos = new ArrayList<>();
        for (String n : List.of("a.png", "b.png")) photos.addAll(images.importer(dossier.resolve(n)));
        Projet v = Projet.vierge(photos, Enregistrement.parDefaut(Enregistrement.Format.JPEG));
        Projet p = new Projet(v.photos(), v.type(), v.points(), v.ecartes(), v.exclues(), v.positions(), v.masques(), v.objectifs(), v.cadrage(), v.reperes(), false,
                ProjectionSortie.PLANE, v.projectionSphere(), Map.of(), v.tons(), false, v.enregistrement(), null);
        p.ecrire(racine.resolve("plan.pano"));
        message = a.traiter(racine.resolve("plan.pano"), Enregistrement.Format.PNG, false, MUET);
        assertTrue(message.contains("Plane") && Files.exists(racine.resolve("plan.jpg")), message);

        // Un dossier peut reprendre les réglages d'un projet, mais pas son nom ni, ici, son type de fichier.
        Projet modele = Projet.lire(racine.resolve("plan.pano"));
        message = a.traiter(dossier, Enregistrement.Format.TIFF, modele, false, false, MUET);
        assertTrue(message.contains("Plane") && Files.exists(racine.resolve("salon.tif")), message);
        images.enregistrer(PanoramaStitcherTest.scene(7), dossier.resolve("c.png"));
        message = a.traiter(dossier, Enregistrement.Format.TIFF, modele, false, false, MUET);
        assertTrue(message.contains("Plane") && message.contains("compte 2 photos et non 3"), message);
        Files.delete(dossier.resolve("c.png"));

        // Une photo écartée ne sert pas, et ce qui la concerne est ignoré.
        Path ailleurs = racine.resolve("ailleurs.png");
        images.enregistrer(PanoramaStitcherTest.scene(7), ailleurs);
        List<Photo> trois = new ArrayList<>(photos);
        trois.addAll(images.importer(ailleurs));
        String id = trois.getLast().id(), a0 = trois.getFirst().id();
        Projet sans = new Projet(Projet.vierge(trois, v.enregistrement()).photos(), v.type(), List.of(new PointControle(a0, 0, 0, id, 0, 0)),
                List.of(new PointControle(id, 0, 0, a0, 0, 0)), java.util.Set.of(id), Map.of(id, new Position(0, 0, 0)), v.masques(), v.objectifs(),
                v.cadrage(), v.reperes(), false, v.projectionPanorama(), v.projectionSphere(), Map.of(), v.tons(), true, v.enregistrement(), null);
        Assemblage.Apercu apercu = a.calculer(new Assemblage.Demande(sans, trois, false), MUET);
        assertEquals(java.util.Set.of(0, 1), java.util.Set.copyOf(apercu.utilisees()));

        Files.delete(dossier.resolve("b.png"));
        assertTrue(assertThrows(StitchException.class, () -> a.traiter(racine.resolve("plan.pano"), Enregistrement.Format.PNG, false, MUET))
                .getMessage().contains("b.png"));
        assertThrows(StitchException.class, () -> a.traiter(dossier, Enregistrement.Format.PNG, false, MUET));
    }

    @Test
    void enfermeLePanoramaDansUnePage(@TempDir Path racine) throws Exception {
        photographier(racine.resolve("p"));
        List<Photo> photos = new ArrayList<>();
        for (String n : List.of("a.png", "b.png")) photos.addAll(images.importer(racine.resolve("p").resolve(n)));
        Assemblage a = new Assemblage(images, new PanoramaStitcher());
        var demande = new Assemblage.Demande(Projet.vierge(photos, Enregistrement.parDefaut(Enregistrement.Format.JPEG)), photos, false);
        Path page = racine.resolve("Vue <été> & \"mer\".html".replaceAll("[<>\"]", "'"));
        a.publier(a.calculer(demande, MUET), demande, page, MUET);
        String html = Files.readString(page);
        assertTrue(html.contains("<title>Vue 'été' &amp; 'mer'</title>"));
        assertFalse(html.contains("@CHAMP@") || html.contains("@IMAGE@") || html.contains("@TITRE@"));
        assertFalse(html.contains("http://") || html.contains("https://"), "la page ne dépend d'aucun site");
        String image = html.substring(html.indexOf("base64,") + 7);
        byte[] jpeg = Base64.getDecoder().decode(image.substring(0, image.indexOf('"')));
        Path extraite = racine.resolve("extraite.jpg");
        Files.write(extraite, jpeg);
        Champ champ = ImageService.lireChamp(extraite);
        assertTrue(html.contains("[%d, %d, %d, %d, %d]".formatted(champ.total(), champ.gauche(), champ.haut(), champ.largeur(), champ.hauteur())));
    }
}
