package pano;

import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.bytedeco.opencv.opencv_core.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

/** Séries prises au téléobjectif : une petite partie de la sphère, très finement. */
class TelephotoTest {

    private static final Suivi MUET = (message, fraction) -> { };
    /** Photos de 6° de large. */
    static final Objectif TELE = new Objectif(0.5 / Math.tan(Math.toRadians(3)), 0, 0);
    static final int L = 1200, H = 800;

    /** Rangées de photos qui se recouvrent d'un bon tiers, avec un horizon à 3° sous le milieu. */
    static List<Mat> serie(int colonnes, int rangees) {
        int total = (int) (2 * Math.PI * TELE.focale() * L) / 64 * 64;
        double demiL = Math.toRadians(2 * colonnes + 3), demiH = Math.toRadians(1.3 * rangees + 2.5);
        int l = (int) (demiL / Math.PI * total), h = (int) (demiH / Math.PI * total);
        Mat scene = new Mat(h, l, CV_8UC3, Scalar.all(120));
        Random r = new Random(5);
        for (int k = 0; k < l * h / 500; k++) {
            int x = r.nextInt(l), y = r.nextInt(h), t = 3 + r.nextInt(14);
            Scalar c = new Scalar(40 + r.nextInt(180), 40 + r.nextInt(180), 40 + r.nextInt(180), 0);
            if (k % 2 == 0) rectangle(scene, new Rect(x, y, t, t), c, -1, LINE_8, 0);
            else circle(scene, new Point(x, y), t, c, -1, LINE_AA, 0);
        }
        List<double[]> poses = new ArrayList<>();
        for (int j = 0; j < rangees; j++)
            for (int i = 0; i < colonnes; i++) {
                double lon = 3.6 * (i - (colonnes - 1) / 2.0) + 0.2 * r.nextGaussian(), lat = 2.4 * (j - (rangees - 1) / 2.0) + 0.1 * r.nextGaussian();
                poses.add(Rotation.produit(Rotation.exponentielle(0, Math.toRadians(lon), 0), Rotation.exponentielle(Math.toRadians(-lat), 0, 0)));
            }
        return poses.parallelStream().map(pose -> {
            Mat mx = new Mat(H, L, CV_32F), my = new Mat(H, L, CV_32F), photo = new Mat();
            FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
            for (int y = 0; y < H; y++)
                for (int x = 0; x < L; x++) {
                    double[] d = Rotation.appliquer(pose, TELE.rayon((x + 0.5 - L / 2.0) / L, (y + 0.5 - H / 2.0) / L));
                    bx.put((float) (Math.atan2(d[0], d[2]) / (2 * Math.PI) * total + l / 2.0 - 0.5));
                    by.put((float) (Math.asin(d[1]) / Math.PI * total / 2 + h / 2.0 - 0.5));
                }
            remap(scene, photo, mx, my, INTER_CUBIC, BORDER_REFLECT, Scalar.BLACK);
            mx.close();
            my.close();
            return photo;
        }).toList();
    }

    static int[][] tailles(List<Mat> photos) {
        return photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
    }

    /** Une petite partie de la sphère doit garder tous ses détails, et l'image être la même que découpée dans la sphère entière. */
    @Test
    void neCalculeQueLaPartiePhotographiee() throws Exception {
        List<Mat> photos = serie(4, 3);
        SphereStitcher assembleur = new SphereStitcher();
        var calage = SphereStitcher.recentrer(assembleur.caler(photos, false, MUET));
        assertEquals(12, calage.alignement().utilisees().size());
        // Sans EXIF, une focale aussi longue ne se devine qu'à quelques pour cent près.
        assertEquals(6, calage.alignement().objectif(0).angleDeVue(), 0.5);
        double focale = calage.alignement().objectif(0).focale();

        var zone = SphereStitcher.zone(calage, Cadrage.NEUTRE, true);
        assertTrue(zone.droite() - zone.gauche() < 20 / 360.0 && zone.bas() - zone.haut() < 11 / 180.0, zone.toString());
        try (var rendu = assembleur.dessiner(photos::get, tailles(photos), calage, zone, 4096, false, MUET);
             Rect c = SphereStitcher.cadre(rendu, false, Cadrage.NEUTRE)) {
            assertEquals(1, (double) rendu.place().largeur() / (2 * Math.PI * focale * L), 0.01);      // rien n'est réduit
            assertEquals((3.6 * 3 + 6) * TELE.focale() / focale, 360.0 * c.width() / rendu.place().largeur(), 0.7);
            assertEquals(ecartType(photos.get(5)), ecartType(new Mat(rendu.image(), new Rect(rendu.image().cols() / 2 - 300, rendu.image().rows() / 2 - 200, 600, 400))), 6);
        }
        try (var partie = assembleur.dessiner(photos::get, tailles(photos), calage, zone, 1024, false, MUET)) {
            int largeur = partie.place().largeur();
            try (var entier = assembleur.dessiner(photos::get, tailles(photos), calage, largeur, MUET)) {
                Fenetre f = partie.place();
                Mat attendue = new Mat(entier.image(), new Rect(f.x(), f.y(), f.l(), f.h())), ecart = new Mat();
                absdiff(attendue, partie.image(), ecart);
                verifierPresquePareil(ecart, "partie");
            }
        }
        // Chaque projection ne garde elle aussi que la partie photographiée.
        for (ProjectionSortie p : ProjectionSortie.POUR_PANORAMA) {
            var plate = new MiseAPlat(p);
            try (var rendu = plate.appliquer(assembleur.apercu(calage, zone, 2048, MUET), Cadrage.NEUTRE, 2048)) {
                assertTrue(rendu.image().cols() > 1000 && rendu.image().cols() <= RenduSpherique.COTE_MAX, p + " " + rendu.image().cols());
                assertEquals(1, 1.0 * countNonZero(rendu.masque()) / rendu.masque().total(), 0.25, p.toString());
            }
        }
        // Le centre choisi reste au milieu de l'image.
        Cadrage centre = Cadrage.NEUTRE.centrer(0.5 + 2 / 360.0, 0.5, true);
        var tourne = SphereStitcher.orienter(calage, centre.rotation());
        var symetrique = SphereStitcher.zone(tourne, centre, true);
        assertEquals(1, symetrique.gauche() + symetrique.droite(), 1e-9);
        assertTrue(symetrique.droite() - symetrique.gauche() < 25 / 360.0);
    }

    /** Assez de photos pour ne plus les comparer toutes entre elles ; la focale se retrouve sans EXIF. */
    @Test
    void assembleUneGrandeSerie() throws Exception {
        List<Mat> photos = serie(8, 7);
        var calage = new SphereStitcher().caler(photos, false, MUET);
        assertEquals(56, calage.alignement().utilisees().size());
        assertEquals(TELE.focale(), calage.alignement().objectif(0).focale(), 0.1);
        assertTrue(calage.alignement().erreur() < 0.0005, "erreur " + calage.alignement().erreur());
        double[][] r = calage.alignement().rotations();
        double focale = calage.alignement().objectif(0).focale();
        double tour = Math.acos(Rotation.scalaire(new double[]{r[0][2], r[0][5], r[0][8]}, new double[]{r[7][2], r[7][5], r[7][8]}));
        assertEquals(Math.toRadians(3.6 * 7) * TELE.focale() / focale, tour, Math.toRadians(1.5), "d'un bout à l'autre");
    }

    /** Deux photos de ciel uni, dans une série en aller-retour : la grille leur donne leur place, reconnue ou indiquée. */
    @Test
    void placeLeCielDapresLaGrille() throws Exception {
        List<Mat> photos = new ArrayList<>(serie(4, 4));
        for (int ligne = 1; ligne < 4; ligne += 2) java.util.Collections.reverse(photos.subList(4 * ligne, 4 * ligne + 4));
        SphereStitcher assembleur = new SphereStitcher();
        var complet = aligner(assembleur, photos, null);
        assertEquals(new Grille(4, 4, Grille.Parcours.LIGNES_ALTERNEES), complet.grille());
        assertTrue(complet.reprises().isEmpty());
        for (int i : new int[]{1, 7}) photos.set(i, new Mat(H, L, CV_8UC3, new Scalar(230, 200, 170, 0)));

        var bonne = new Grille(4, 4, Grille.Parcours.AUTO);
        for (Grille g : new Grille[]{null, bonne, new Grille(8, 2, Grille.Parcours.LIGNES)}) {
            var a = aligner(new SphereStitcher(), photos, g);
            if (g != null && g != bonne) {                       // une grille fausse ne sert pas, mais ne gêne pas non plus
                assertNull(a.grille());
                assertEquals(14, a.utilisees().size());
                continue;
            }
            assertEquals(Grille.Parcours.LIGNES_ALTERNEES, a.grille().parcours());
            assertEquals(java.util.Set.of(1, 7), a.reprises());
            for (int i : a.reprises()) {
                double[] attendue = Rotation.produit(complet.rotations()[i], Rotation.identite());
                double[] repere = Rotation.produit(a.rotations()[0], Rotation.transposee(complet.rotations()[0]));
                assertEquals(0, Math.toDegrees(Gabarit.ecart(Rotation.produit(repere, attendue), a.rotations()[i])), 1, "photo " + i);
            }
        }
    }

    private static AlignementSpherique.Resultat aligner(SphereStitcher assembleur, List<Mat> photos, Grille grille) throws Exception {
        var serie = new Grille.Serie(grille, java.util.stream.IntStream.range(0, photos.size()).toArray(), photos.size(), java.util.Set.of());
        return assembleur.aligner(photos, new int[photos.size()], List.of(), List.of(), List.of(), java.util.Map.of(), serie, false, MUET);
    }

    /** Écrit la série sur le disque et calcule son aperçu. */
    private record Serie(Assemblage assemblage, Assemblage.Demande demande, Assemblage.Apercu apercu) {
    }

    private static Serie preparer(List<Mat> photos, Path dossier) throws Exception {
        ImageService images = new ImageService();
        List<Photo> lues = new ArrayList<>();
        for (int i = 0; i < photos.size(); i++) {
            Path fichier = dossier.resolve("photo%02d.png".formatted(i));
            images.enregistrer(photos.get(i), fichier);
            lues.addAll(images.importer(fichier));
        }
        // Orientable : le moteur maison, même si l'assembleur ordinaire suffirait.
        Projet v = Projet.vierge(lues, Enregistrement.parDefaut(Enregistrement.Format.PNG));
        Projet p = new Projet(v.photos(), MainView.Type.SIMPLE, v.points(), v.ecartes(), v.exclues(), v.positions(), v.masques(), v.objectifs(), Cadrage.NEUTRE.pencher(3), v.reperes(),
                true, v.projectionPanorama(), v.projectionSphere(), v.reglages(), v.tons(), false, v.enregistrement(), null);
        Assemblage a = new Assemblage(images, new PanoramaStitcher());
        var demande = new Assemblage.Demande(p, lues, false);
        return new Serie(a, demande, a.calculer(demande, MUET));
    }

    /** Par morceaux ou d'un coup, l'image doit être la même : ni raccord visible, ni décalage, retouche comprise. */
    @Test
    void calculeParMorceaux(@TempDir Path dossier) throws Exception {
        List<Mat> photos = serie(4, 3);
        Serie s = preparer(photos, dossier);
        var sphere = s.apercu.sphere();
        assertNotNull(sphere, s.apercu.message());
        assertEquals(12, s.apercu.utilisees().size());
        List<double[]> tour = new ArrayList<>();
        for (int k = 0; k < 24; k++) tour.add(s.apercu.pivot().vise(sphere.cadrage(), new double[]{0.5 + 0.04 * Math.cos(k * Math.PI / 12), 0.5 + 0.06 * Math.sin(k * Math.PI / 12)}));
        var retouche = s.assemblage.rendre(sphere.avec(List.of(Tampon.entourer(tour))), MUET);
        sphere = retouche.sphere();
        assertNotNull(sphere.tampons().getFirst().deplacement());

        SphereStitcher moteur = new SphereStitcher();
        for (ProjectionSortie type : List.of(ProjectionSortie.SPHERIQUE, ProjectionSortie.PLANE)) {
            var vue = s.assemblage.rendre(sphere.avec(new MiseAPlat(type)), MUET);
            var brut = sphere.retoucher(moteur.dessiner(photos::get, tailles(photos), sphere.calage(), sphere.zone(), 8192, false, MUET), null);
            try (var entier = new MiseAPlat(type).appliquer(brut, sphere.cadrage(), 8192);
                 var grande = s.assemblage.grande(vue, s.demande, entier.place(), false, MUET)) {
                assertTrue(grande.largeur() > 3000 && grande.hauteur() > 1500, grande.place.toString());
                grande.cote = 1100;
                for (int y = 0; y < grande.hauteur(); y += grande.hauteurBande()) {
                    int h = Math.min(grande.hauteurBande(), grande.hauteur() - y);
                    Mat ecart = new Mat(), bande = grande.bande(y, h);
                    absdiff(bande, new Mat(entier.image(), new Rect(0, y, grande.largeur(), h)), ecart);
                    // Au bord noir, deux calculs du même pixel peuvent choisir l'image ou le vide.
                    Mat nets = new Mat(), dedans = new Mat(entier.masque(), new Rect(0, y, grande.largeur(), h)).clone();
                    erode(dedans, dedans, getStructuringElement(MORPH_RECT, new Size(9, 9)));
                    ecart.copyTo(nets, dedans);
                    verifierPresquePareil(nets, type + ", bande " + y);
                }
            }
        }
    }

    /** La fusion étale loin de légers écarts de teinte, qui dépendent un peu du découpage et du processeur : rien de visible. */
    private static void verifierPresquePareil(Mat ecart, String quoi) {
        assertTrue(maximum(ecart) <= 10, quoi + " : " + maximum(ecart));
        Mat nets = new Mat();
        threshold(ecart.reshape(1), nets, 2, 255, THRESH_BINARY);
        assertTrue(countNonZero(nets) < 0.002 * nets.total(), quoi + ", valeurs différentes : " + countNonZero(nets) + " sur " + nets.total());
    }

    /** Une image connue, donnée par bandes. */
    private static GrandeImage image(Mat m) {
        return new GrandeImage(Fenetre.entiere(m.cols(), m.rows()), m.depth() == CV_16U, Couleurs.NEUTRE, MUET) {
            @Override
            Mat morceau(Fenetre f) {
                return new Mat(m, new Rect(f.x(), f.y(), f.l(), f.h())).clone();
            }

            @Override
            public void close() {
            }
        };
    }

    @Test
    void ecritAuFurEtAMesure(@TempDir Path dossier) throws Exception {
        Mat huit = new Mat();
        resize(serie(1, 1).getFirst(), huit, new Size(2347, 1531));
        Mat seize = new Mat();
        huit.convertTo(seize, CV_16U, 251, 77);
        ImageService images = new ImageService();
        Prise prise = new Prise("Sony", "α7", null, "2026:12:28 14:05:00", null, null, 100, new double[]{48.5, 7.75, 140});
        for (Mat m : List.of(huit, seize)) {
            for (var c : Enregistrement.Compression.values()) {
                for (boolean big : new boolean[]{false, true}) {
                    Path tiff = dossier.resolve("essai.tif");
                    Ecrivain.tiff(image(m), c, prise, "Champ visuel", tiff, big);
                    assertEquals(big ? 43 : 42, Files.readAllBytes(tiff)[2]);
                    verifier(m, images.charger(tiff), 0);
                }
                Path png = dossier.resolve("essai.png");
                Ecrivain.png(image(m), c, prise, "Champ visuel", png);
                verifier(m, images.charger(png), 0);
                assertEquals("2026:12:28 14:05:00", Prise.lire(png).date());
            }
        }
        Prise relue = Prise.lire(dossier.resolve("essai.png"));
        assertEquals(48.5, relue.lieu()[0], 1e-4);
        Path jpeg = dossier.resolve("essai.jpg");
        Champ champ = new Champ(20000, 5000, 4000, huit.cols(), huit.rows());
        Ecrivain.jpeg(image(huit), 95, ImageService.segments(champ, huit.cols(), huit.rows(), prise.exif("Champ visuel")), jpeg);
        verifier(huit, images.charger(jpeg), 90);
        assertEquals(champ, ImageService.lireChamp(jpeg));
        assertEquals("Sony", Prise.lire(jpeg).marque());
    }

    /** Au-delà de 2 Go une fois décompressée, l'image ne tient plus dans un tableau Java ; ici, une bande de couleur en marque la fin. */
    @Test
    void ecritUnJpegDePlusDeDeuxGigaoctets(@TempDir Path dossier) throws Exception {
        int l = 60_000, h = 12_288;
        assertTrue(3L * l * h > Integer.MAX_VALUE);
        Path fichier = dossier.resolve("grande.jpg");
        try (GrandeImage image = new GrandeImage(Fenetre.entiere(l, h), false, Couleurs.NEUTRE, MUET) {
            @Override
            Mat morceau(Fenetre f) {
                return new Mat(f.h(), f.l(), CV_8UC3, Scalar.all(f.y() + f.h() == h ? 200 : 60));
            }

            @Override
            public void close() {
            }
        }) {
            Ecrivain.jpeg(image, 80, List.of(), fichier);
        }
        try (var flux = javax.imageio.ImageIO.createImageInputStream(fichier.toFile())) {
            var lecteur = javax.imageio.ImageIO.getImageReaders(flux).next();
            lecteur.setInput(flux);
            assertEquals(l, lecteur.getWidth(0));
            assertEquals(h, lecteur.getHeight(0));
            var p = lecteur.getDefaultReadParam();
            p.setSourceSubsampling(64, 64, 0, 0);
            var petite = lecteur.read(0, p);
            assertEquals(60, petite.getRGB(petite.getWidth() - 1, 0) & 0xFF, 2);
            assertEquals(200, petite.getRGB(petite.getWidth() - 1, petite.getHeight() - 1) & 0xFF, 2);
            lecteur.dispose();
        }
    }

    /** Une photo devenue illisible en cours de route est signalée telle quelle, quel que soit le format. */
    @Test
    void signaleUneErreurEnCoursDEcriture(@TempDir Path dossier) {
        for (int k = 0; k < 3; k++) {
            GrandeImage coupee = new GrandeImage(Fenetre.entiere(700, 3000), false, Couleurs.NEUTRE, MUET) {
                @Override
                Mat morceau(Fenetre f) throws java.io.IOException {
                    if (f.y() > 0) throw new java.io.IOException("photo illisible");
                    return new Mat(f.h(), f.l(), CV_8UC3, Scalar.all(90));
                }

                @Override
                public void close() {
                }
            };
            int format = k;
            Prise prise = new Prise("Sony", "α7", null, null, null, null, 100, null);
            Path fichier = dossier.resolve("essai" + k);
            var erreur = assertThrows(java.io.IOException.class, () -> {
                if (format == 0) Ecrivain.jpeg(coupee, 90, List.of(), fichier);
                else if (format == 1) Ecrivain.png(coupee, Enregistrement.Compression.NORMALE, prise, null, fichier);
                else Ecrivain.tiff(coupee, Enregistrement.Compression.NORMALE, prise, null, fichier, false);
            });
            assertEquals("photo illisible", erreur.getMessage());
        }
    }

    private static void verifier(Mat attendue, Mat lue, double tolerance) {
        assertEquals(attendue.cols(), lue.cols());
        assertEquals(attendue.rows(), lue.rows());
        assertEquals(attendue.type(), lue.type());
        Mat ecart = new Mat();
        absdiff(attendue, lue, ecart);
        assertTrue(maximum(ecart) <= tolerance, "écart " + maximum(ecart));
        assertTrue(mean(ecart).get(0) <= tolerance / 20);
    }

    /** Le chemin complet, de l'aperçu au fichier. */
    @Test
    void enregistreUneGrandeImage(@TempDir Path dossier) throws Exception {
        Serie s = preparer(serie(4, 3), dossier);
        double l = s.apercu.detail()[0], h = s.apercu.detail()[1];
        assertTrue(l > 3000 && l < 4500 && h > 1800, l + " × " + h);
        var limites = new Enregistrement.Limites(0.1, 0.2, 0.9, 1);
        for (var format : Enregistrement.Format.values()) {
            var choix = new Enregistrement(format, 95, Enregistrement.Compression.NORMALE, false, Enregistrement.Taille.DETAILS, 0, limites);
            Path fichier = dossier.resolve("sortie." + format.extensions.getFirst());
            Fenetre place = Assemblage.placeDetaillee(s.apercu, s.demande, choix, format == Enregistrement.Format.JPEG);
            String message = s.assemblage.exporterGrand(s.apercu, s.demande, choix, place, fichier, MUET);
            assertTrue(message.startsWith("Image enregistrée") && message.contains("millions"), message);
            try (Mat lue = new ImageService().charger(fichier)) {
                assertEquals(0.8 * l, lue.cols(), 2);
                assertEquals(0.8 * h, lue.rows(), 2);
            }
        }
        Path page = dossier.resolve("Vue d'été.html");
        String message = s.assemblage.publierDetails(s.apercu, s.demande, page, MUET);
        Path carres = dossier.resolve("Vue d'été-images");
        int n = Tuiles.niveaux((int) l, (int) h);
        assertEquals(3, n);
        ImageService images = new ImageService();
        try (Mat petit = images.charger(carres.resolve("0/0_0.jpg")); Mat coin = images.charger(carres.resolve("3/0_0.jpg"));
             Mat fin = images.charger(carres.resolve("3/%d_%d.jpg".formatted((int) (h - 1) / 512, (int) (l - 1) / 512)))) {
            assertEquals(Math.ceil(l / 8), petit.cols(), 1);
            assertEquals(512, coin.cols());
            assertEquals((l - 1) % 512 + 1, fin.cols(), 2);
        }
        assertTrue(message.contains("Vue d'été-images"), message);
        String html = Files.readString(page);
        assertTrue(html.contains("Vue%20d%27%C3%A9t%C3%A9-images/") && !html.contains("{{") && !html.contains("@"), "page complète");
        assertThrows(java.io.IOException.class, () -> s.assemblage.publierDetails(s.apercu, s.demande, page, MUET));
        try (var fichiers = Files.list(dossier)) {
            assertTrue(fichiers.noneMatch(f -> f.toString().endsWith(".partiel") || f.getFileName().toString().startsWith("carres")));
        }
    }

    static double maximum(Mat m) {
        try (DoublePointer min = new DoublePointer(1); DoublePointer max = new DoublePointer(1)) {
            minMaxLoc(m.reshape(1), min, max, null, null, null);
            return max.get();
        }
    }

    private static double ecartType(Mat m) {
        Mat moyenne = new Mat(), ecart = new Mat();
        meanStdDev(m, moyenne, ecart);
        return ecart.createIndexer().getDouble(0);
    }
}
