package pano;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProjetTest {

    private static Projet exemple(Path dossier) throws IOException {
        Path a = dossier.resolve("Été à la mer = 1.jpg"), b = dossier.resolve("double.jpg");
        Files.createFile(a);
        Files.createFile(b);
        List<Projet.Reference> photos = List.of(new Projet.Reference(a, Photo.Partie.ENTIERE),
                new Projet.Reference(b, Photo.Partie.GAUCHE), new Projet.Reference(b, Photo.Partie.DROITE));
        String un = photos.get(0).id(), deux = photos.get(1).id(), trois = photos.get(2).id();
        return new Projet(photos, MainView.Type.SPHERE, List.of(new PointControle(un, 0.1, -0.2, trois, 1 / 3.0, 0.4)),
                List.of(new PointControle(un, 0.2, 0.1, deux, -0.3, 0), new PointControle(deux, 0, 0, trois, 0.25, 0)), Set.of(trois),
                Map.of(deux, new Position(12, -90, 3.5)),
                Map.of(trois, Masque.vierge(300, 200).peindre(100, 100, 400, 300, 40, Masque.EFFACER).peindre(500, 100, 600, 100, 10, Masque.GARDER)),
                Map.of("clé | \"bizarre\"", new IndiceObjectif(null, 0.8, true), "z", IndiceObjectif.choisi(Objectif.Type.EQUISOLIDE, 15)),
                Cadrage.NEUTRE.centrer(0.3, 0.6, false).pencher(4), Map.of(un, Rotation.exponentielle(0.1, 0.2, 0.3)), true,
                ProjectionSortie.POUR_PANORAMA.getLast(), ProjectionSortie.POUR_SPHERE.getLast(), Map.of(ProjectionSortie.PANINI, 140.0),
                new Tons(0.5, -0.25, 1), false, new Enregistrement(Enregistrement.Format.TIFF, 80, Enregistrement.Compression.FORTE, false,
                Enregistrement.Taille.LIBRE, 1234, new Enregistrement.Limites(0.1, 0.2, 0.8, 0.9)),
                new Retouche(b, Rotation.exponentielle(1, 0.5, 0), null), new Couleurs(0.1, -0.2, 1, 0),
                List.of(tampon(), tampon().ailleurs().copier(new double[]{0, 0, 1}).ajuster(new Tampon.Forme(1.5, 0.75, -30, 0.25), Cadrage.NEUTRE.pencher(5))),
                Map.of(photos.getFirst().id(), Rotation.exponentielle(0.1, 0.2, 0.3)), new Grille(3, 1, Grille.Parcours.LIGNES_ALTERNEES));
    }

    @Test
    void reprendLesReglagesDunAutre(@TempDir Path dossier) throws Exception {
        Projet modele = exemple(dossier);
        List<Projet.Reference> photos = java.util.stream.Stream.of("c", "d", "e").map(n -> new Projet.Reference(dossier.resolve(n), Photo.Partie.ENTIERE)).toList();
        Projet v = Projet.vierge(List.of(), Enregistrement.parDefaut(Enregistrement.Format.JPEG));
        Map<String, double[]> places = Map.of(photos.getFirst().id(), Rotation.exponentielle(0, 1, 0));
        Projet p = new Projet(photos, v.type(), List.of(), List.of(), Set.of(), Map.of(), Map.of(), Map.of(), v.cadrage(), places, false,
                v.projectionPanorama(), v.projectionSphere(), Map.of(), v.tons(), true, v.enregistrement(), null, v.couleurs(), List.of(tampon()), Map.of(), null);

        Projet n = p.selon(modele, List.of(), false);
        assertEquals(photos, n.photos());
        assertEquals(modele.type(), n.type());
        assertEquals(modele.couleurs(), n.couleurs());
        assertEquals(modele.enregistrement(), n.enregistrement());
        assertEquals(modele.projectionSphere(), n.projectionSphere());
        assertSame(modele.cadrage(), n.cadrage());
        assertEquals(modele.grille(), n.grille());
        assertTrue(n.masques().isEmpty() && n.points().isEmpty() && n.exclues().isEmpty());
        String un = photos.getFirst().id();
        assertArrayEquals(modele.reperes().get(modele.photos().getFirst().id()), n.gabarit().get(un));
        // Le défaut recouvert ici reste au même endroit de la photo.
        assertArrayEquals(Rotation.appliquer(Rotation.transposee(places.get(un)), tampon().centre()),
                Rotation.appliquer(Rotation.transposee(n.reperes().get(un)), n.tampons().getFirst().centre()), 1e-9);
        assertEquals(Set.of(photos.getLast().id()), p.selon(modele, List.of(), true).masques().keySet());

        Projet deux = new Projet(photos.subList(0, 2), v.type(), List.of(), List.of(), Set.of(), Map.of(), Map.of(), Map.of(), v.cadrage(), places, false,
                v.projectionPanorama(), v.projectionSphere(), Map.of(), v.tons(), true, v.enregistrement(), null);
        n = deux.selon(modele, List.of(), true);
        assertTrue(n.gabarit().isEmpty() && n.masques().isEmpty() && n.cadrage() == Cadrage.NEUTRE);
        assertEquals(modele.tons(), n.tons());
        assertTrue(modele.ecartDeNombre(2).contains("3 photos et non 2") && modele.ecartDeNombre(3).isEmpty());
    }

    private static Tampon tampon() {
        List<double[]> tour = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) tour.add(Rotation.unitaire(new double[]{0.1 * Math.cos(i * Math.PI / 15), 0.2 + 0.1 * Math.sin(i * Math.PI / 15), 1}));
        return Tampon.entourer(tour);
    }

    @Test
    void retrouveTout(@TempDir Path dossier) throws Exception {
        Projet p = exemple(dossier), lu;
        Path fichier = dossier.resolve("projet é.pano");
        p.ecrire(fichier);
        p.ecrire(fichier);                       // remplace le précédent
        lu = Projet.lire(fichier);
        assertEquals(p.photos(), lu.photos());
        assertEquals(p.type(), lu.type());
        assertEquals(p.points(), lu.points());
        assertEquals(p.ecartes(), lu.ecartes());
        assertEquals(p.exclues(), lu.exclues());
        assertEquals(p.positions(), lu.positions());
        assertEquals(p.objectifs(), lu.objectifs());
        assertEquals(p.reglages(), lu.reglages());
        assertEquals(p.tons(), lu.tons());
        assertEquals(p.couleurs(), lu.couleurs());
        assertEquals(1, lu.gabarit().size());
        assertArrayEquals(Rotation.exponentielle(0.1, 0.2, 0.3), lu.gabarit().get(p.photos().getFirst().id()));
        assertEquals(2, lu.tampons().size());
        for (int i = 0; i < 2; i++) {
            assertEquals(p.tampons().get(i).essai(), lu.tampons().get(i).essai());
            assertArrayEquals(p.tampons().get(i).centre(), lu.tampons().get(i).centre(), 1e-6);
            assertArrayEquals(p.tampons().get(i).visee(), lu.tampons().get(i).visee());
            assertEquals(p.tampons().get(i).forme(), lu.tampons().get(i).forme());
            if (i == 1) assertArrayEquals(p.tampons().get(i).bas(), lu.tampons().get(i).bas(), 1e-9);
        }
        assertEquals(p.enregistrement(), lu.enregistrement());
        assertEquals(p.projectionSphere(), lu.projectionSphere());
        assertEquals(p.projectionPanorama(), lu.projectionPanorama());
        assertEquals(p.retouche().fichier(), lu.retouche().fichier());
        assertArrayEquals(p.retouche().rotation(), lu.retouche().rotation());
        assertTrue(lu.orientable());
        assertFalse(lu.recadrer());
        assertArrayEquals(p.cadrage().rotation(), lu.cadrage().rotation());
        assertTrue(lu.cadrage().centreVertical());
        String id = p.photos().getLast().id();
        assertArrayEquals(p.masques().get(id).teintes(), lu.masques().get(id).teintes());
        assertArrayEquals(p.reperes().values().iterator().next(), lu.reperes().values().iterator().next());
        assertEquals(p.empreinte(), lu.empreinte());
        try (var fichiers = Files.list(dossier)) {
            assertEquals(3, fichiers.count(), "aucun fichier provisoire ne reste");
        }
    }

    /** Les programmes 1.5 et plus anciens doivent refuser proprement ce qu'ils ne savent pas faire, et rien d'autre. */
    @Test
    void annonceUneSurfacePlate(@TempDir Path dossier) throws Exception {
        Path fichier = dossier.resolve("p.pano");
        exemple(dossier).ecrire(fichier);
        String texte = Files.readString(fichier);
        assertTrue(texte.contains("version=1"));
        Files.writeString(fichier, texte.replaceFirst("(?m)^type=.*$", "type=PLAT").replaceFirst("(?m)^enregistrement.informations=.*$", "enregistrement.informations=false"));
        Projet plat = Projet.lire(fichier);
        assertEquals(MainView.Type.PLAT, plat.type());
        assertFalse(plat.enregistrement().informations());
        plat.ecrire(fichier);
        assertTrue(Files.readString(fichier).contains("version=2"));
        assertFalse(Projet.lire(fichier).enregistrement().informations());
        Files.writeString(fichier, texte.replaceFirst("(?m)^enregistrement.informations=.*$", ""));
        assertTrue(Projet.lire(fichier).enregistrement().informations());
    }

    @Test
    void suitLesPhotosDeplacees(@TempDir Path racine) throws Exception {
        Path avant = Files.createDirectories(racine.resolve("avant/photos"));
        exemple(avant).ecrire(racine.resolve("avant/essai.pano"));
        Path apres = Files.move(racine.resolve("avant"), racine.resolve("après"));
        Projet lu = Projet.lire(apres.resolve("essai.pano"));
        assertEquals(apres.resolve("photos/double.jpg"), lu.photos().getLast().fichier());
        assertTrue(lu.masques().containsKey(lu.photos().getLast().id()));
        // Photos posées à côté du projet, sans leur sous-dossier.
        Files.move(apres.resolve("photos/double.jpg"), apres.resolve("double.jpg"));
        assertEquals(apres.resolve("double.jpg"), Projet.lire(apres.resolve("essai.pano")).photos().getLast().fichier());
    }

    @Test
    void refuseUnFichierAbime(@TempDir Path dossier) throws Exception {
        Path fichier = dossier.resolve("p.pano");
        exemple(dossier).ecrire(fichier);
        String bon = Files.readString(fichier);
        for (String mauvais : List.of("", "bonjour", bon.substring(0, bon.length() / 2),
                bon.replaceFirst("(?m)^masque.2=.*$", "masque.2=9 9 AAAA"), bon.replaceFirst("(?m)^point.0=\\d", "point.0=7"),
                bon.replaceFirst("(?m)^tons=.*$", "tons=NaN 0 0"),
                bon.replaceFirst("(?m)^tampon.0.contour=.*$", "tampon.0.contour=1 0 0 0 1 0 -1 0 0"))) {
            Files.writeString(fichier, mauvais);
            assertTrue(assertThrows(IOException.class, () -> Projet.lire(fichier)).getMessage().contains("abîmé"), mauvais);
        }
        Files.write(fichier, new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
        assertThrows(IOException.class, () -> Projet.lire(fichier));
        Files.writeString(fichier, bon.replace("version=1", "version=3"));
        assertTrue(assertThrows(IOException.class, () -> Projet.lire(fichier)).getMessage().contains("plus récente"));
    }
}
