package pano;

import org.bytedeco.opencv.opencv_core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;
import static org.junit.jupiter.api.Assertions.*;

/** Photographie une sphère artificielle sous des angles connus, puis vérifie qu'ils sont retrouvés. */
class SphereStitcherTest {

    private static final Objectif CLASSIQUE = new Objectif(0.5 / Math.tan(Math.toRadians(40)), 0.05, 0);
    private static final Objectif FISHEYE = new Objectif(Objectif.Type.EQUISOLIDE, 0.44, 0.03, 0, Objectif.SANS_CERCLE);
    private static final Suivi MUET = (message, fraction) -> { };

    private final List<double[]> orientations = new ArrayList<>();
    private final List<Mat> photos = new ArrayList<>();

    private Objectif optique;

    private void photographier(Objectif objectif) {
        optique = objectif;
        Random r = new Random(4);
        int l = 2048, h = 1024;
        Mat sphere = new Mat(h, l, CV_8UC3, new Scalar(120, 120, 120, 0));
        for (int i = 0; i < 9000; i++) {
            int x = r.nextInt(l), y = r.nextInt(h), t = 3 + r.nextInt(9);
            Scalar c = new Scalar(30 + r.nextInt(190), 30 + r.nextInt(190), 30 + r.nextInt(190), 0);
            for (int d = -l; d <= l; d += l) circle(sphere, new Point(x + d, y), t, c, -1, LINE_AA, 0);
        }
        boolean fisheye = objectif.type() != Objectif.Type.RECTILIGNE;
        for (int lat : fisheye ? new int[]{0} : new int[]{0, -50, 50})
            for (int lon = 0; lon < 360; lon += fisheye ? 60 : 45) ajouter(sphere, lon + r.nextGaussian(), lat + r.nextGaussian());
        ajouter(sphere, 10, -89);
        ajouter(sphere, 30, 89);
    }

    private void ajouter(Mat sphere, double lon, double lat) {
        double[] rotation = Rotation.produit(Rotation.exponentielle(0, Math.toRadians(lon), 0),
                Rotation.exponentielle(Math.toRadians(-lat), 0, 0));
        int l = 640, h = 480;
        Mat mx = new Mat(h, l, CV_32F), my = new Mat(h, l, CV_32F), photo = new Mat();
        FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
        for (int y = 0; y < h; y++)
            for (int x = 0; x < l; x++) {
                double[] d = Rotation.appliquer(rotation,
                        optique.rayon((x + 0.5 - l / 2.0) / l, (y + 0.5 - h / 2.0) / l));
                bx.put((float) ((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * sphere.cols() - 0.5));
                by.put((float) ((Math.asin(d[1]) / Math.PI + 0.5) * sphere.rows() - 0.5));
            }
        remap(sphere, photo, mx, my, INTER_LINEAR, BORDER_WRAP, Scalar.BLACK);
        orientations.add(rotation);
        photos.add(photo);
    }

    @Test
    void reconstitueUneSphereComplete(@TempDir Path dossier) throws Exception {
        verifier(CLASSIQUE, dossier);
    }

    @Test
    void reconnaitUnFisheye(@TempDir Path dossier) throws Exception {
        verifier(FISHEYE, dossier);
    }

    private void verifier(Objectif objectif, Path dossier) throws Exception {
        photographier(objectif);
        SphereStitcher assembleur = new SphereStitcher();
        var calage = assembleur.caler(photos, false, MUET);

        assertEquals(photos.size(), calage.alignement().utilisees().size());
        assertTrue(SphereStitcher.couvreSphere(calage.alignement(), photos));
        // Les points montrés à l'utilisateur relient toutes les photos, et désignent bien le même détail.
        var communs = calage.alignement().communs();
        for (int i = 0; i < photos.size(); i++) {
            int photo = i;
            assertTrue(communs.stream().anyMatch(c -> c.i() == photo || c.j() == photo), "photo " + i);
        }
        assertTrue(communs.stream().filter(c -> c.ecart() < AlignementSpherique.ERREUR_SUSPECTE).count() > 0.98 * communs.size());
        // Un clic sur une photo est reporté au bon endroit de l'autre.
        int justes = 0, essais = 0;
        for (int k = 0; k < communs.size(); k += Math.max(1, communs.size() / 200)) {
            var c = communs.get(k);
            Mat a = photos.get(c.i()), b = photos.get(c.j());
            var e = Report.estimer(Report.parCalage(calage.alignement(), c.i(), c.j(), a, b), a, b, c.couple()[0], c.couple()[1]);
            essais++;
            if (e != null && Math.hypot(e.u() - c.couple()[2], e.v() - c.couple()[3]) < 0.003) justes++;
        }
        assertTrue(justes >= 0.95 * essais, justes + " reports justes sur " + essais);
        Objectif trouve = calage.alignement().objectif(0);
        assertEquals(objectif.type(), trouve.type());
        assertEquals(objectif.angleDeVue(), trouve.angleDeVue(), 0.5);
        double[][] trouvees = calage.alignement().rotations();
        double[] repere = Rotation.produit(orientations.getFirst(), Rotation.transposee(trouvees[0]));
        for (int i = 0; i < trouvees.length; i++) {
            double[] a = Rotation.produit(repere, trouvees[i]), b = orientations.get(i);
            for (int k = 0; k < 9; k++) assertEquals(b[k], a[k], 0.005, "photo " + i);
        }

        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        var rendu = assembleur.dessiner(photos::get, tailles, calage, 1024, MUET);
        assertEquals(1024, rendu.image().cols());
        assertEquals(512, rendu.image().rows());
        assertTrue(rendu.couverture() > 0.999, "couverture " + rendu.couverture());

        Path fichier = dossier.resolve("sphère.jpg");
        ImageService images = new ImageService();
        images.enregistrer(rendu.image(), Champ.complet(1024, 512), Enregistrement.parDefaut(Enregistrement.Format.JPEG), fichier);
        assertTrue(Files.readString(fichier, StandardCharsets.ISO_8859_1)
                .contains("GPano:ProjectionType=\"equirectangular\""));
        assertEquals(1024, images.charger(fichier).cols());
    }

    /** Trois photos fisheye de suite, la première n'étant pas au milieu : le panorama ne doit pas être coupé. */
    @Test
    void recentreEtDecoupeUnPanoramaPartiel() throws Exception {
        photographier(FISHEYE);
        List<Mat> trois = List.of(photos.get(0), photos.get(1), photos.get(2));
        SphereStitcher assembleur = new SphereStitcher();
        var calage = SphereStitcher.recentrer(assembleur.caler(trois, false, MUET));
        assertFalse(SphereStitcher.couvreSphere(calage.alignement(), trois));
        int[][] tailles = trois.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        var rendu = assembleur.dessiner(trois::get, tailles, calage, 1024, MUET);
        Mat entier = decouper(rendu, false), recadre = decouper(rendu, true);
        int largeur = rendu.image().cols();
        assertTrue(entier.cols() > largeur * 0.7 && entier.cols() < largeur * 0.9, "largeur " + entier.cols());
        assertTrue(recadre.cols() > largeur * 0.5 && recadre.cols() <= entier.cols(), "largeur " + recadre.cols());
        assertTrue(recadre.rows() > 100 && recadre.rows() < entier.rows(), "hauteur " + recadre.rows());
    }

    /** Trois photos de 80° espacées de 45° : 170° en tout, quel que soit le moteur. */
    @Test
    void inscritLeChampVisuel(@TempDir Path dossier) throws Exception {
        photographier(CLASSIQUE);
        List<Mat> trois = List.of(photos.get(0), photos.get(1), photos.get(2));
        var opencv = new PanoramaStitcher().assembler(trois, false);
        assertEquals(170, opencv.champ().horizontal(), 6);

        SphereStitcher assembleur = new SphereStitcher();
        var calage = SphereStitcher.recentrer(assembleur.caler(trois, false, MUET));
        int[][] tailles = trois.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        var rendu = assembleur.dessiner(trois::get, tailles, calage, 2048, MUET);
        Champ champ = Champ.complet(rendu.image().cols(), rendu.image().rows())
                .decouper(SphereStitcher.cadre(rendu, false, Cadrage.NEUTRE));
        assertEquals(170, champ.horizontal(), 4);
        assertEquals(champ.vertical(), opencv.champ().vertical(), 4);

        Path fichier = dossier.resolve("partiel.jpg");
        new ImageService().enregistrer(opencv.image(), opencv.champ(), Enregistrement.parDefaut(Enregistrement.Format.JPEG), fichier);
        assertTrue(Files.readString(fichier, StandardCharsets.ISO_8859_1)
                .contains("GPano:CroppedAreaLeftPixels=\"" + opencv.champ().gauche() + "\""));
        assertEquals(opencv.champ(), ImageService.lireChamp(fichier));
        String description = com.drew.imaging.ImageMetadataReader.readMetadata(fichier.toFile())
                .getFirstDirectoryOfType(com.drew.metadata.exif.ExifIFD0Directory.class)
                .getString(com.drew.metadata.exif.ExifIFD0Directory.TAG_IMAGE_DESCRIPTION);
        assertTrue(description.startsWith("Champ visuel : 1"), description);
        assertEquals(opencv.image().cols(), new ImageService().charger(fichier).cols());
    }

    private static Mat decouper(RenduSpherique.Resultat rendu, boolean sansBordNoir) {
        return new Mat(rendu.image(), SphereStitcher.cadre(rendu, sansBordNoir, Cadrage.NEUTRE)).clone();
    }

    /** Ce qui était en (u, v) arrive au centre, l'image reste la même ailleurs et le détail suit la rotation. */
    @Test
    void placeLePointChoisiAuCentre() throws Exception {
        photographier(FISHEYE);
        SphereStitcher assembleur = new SphereStitcher();
        var calage = assembleur.caler(photos, false, MUET);
        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        Mat avant = assembleur.dessiner(photos::get, tailles, calage, 1024, MUET).image();
        for (Cadrage c : List.of(Cadrage.NEUTRE.centrer(0.8, 0.35, true), Cadrage.NEUTRE.centrer(0.8, 0.35, false),
                Cadrage.NEUTRE.pencher(90), Cadrage.NEUTRE.basculer(-30).centrer(0.1, 0.6, true).pencher(12))) {
            var rendu = assembleur.dessiner(photos::get, tailles, SphereStitcher.orienter(calage, c.rotation()), 1024, MUET);
            assertTrue(rendu.couverture() > 0.999);
            // Image attendue : l'originale simplement rééchantillonnée.
            Mat mx = new Mat(512, 1024, CV_32F), my = new Mat(512, 1024, CV_32F), attendue = new Mat(), ecart = new Mat();
            FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
            for (int y = 0; y < 512; y++)
                for (int x = 0; x < 1024; x++) {
                    double lon = ((x + 0.5) / 1024 - 0.5) * 2 * Math.PI, lat = ((y + 0.5) / 512 - 0.5) * Math.PI;
                    double[] d = Rotation.appliquer(Rotation.transposee(c.rotation()), new double[]{
                            Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)});
                    bx.put((float) ((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * 1024 - 0.5));
                    by.put((float) ((Math.asin(Math.clamp(d[1], -1, 1)) / Math.PI + 0.5) * 512 - 0.5));
                }
            remap(avant, attendue, mx, my, INTER_CUBIC, BORDER_WRAP, Scalar.BLACK);
            absdiff(rendu.image(), attendue, ecart);
            Scalar moyenne = mean(new Mat(ecart, new Rect(0, 100, 1024, 312)));
            assertTrue(moyenne.get(1) < 12, "écart " + moyenne.get(1));
        }
        verifierCentre(Cadrage.NEUTRE.centrer(0.8, 0.35, false), 0.8, 0.35, 0);
        verifierCentre(Cadrage.NEUTRE.centrer(0.8, 0.35, true), 0.8, 0.35, -0.15 * Math.PI);
        // Un clic après un redressement ne le défait pas ; pencher ne déplace pas le centre.
        Cadrage droit = Cadrage.NEUTRE.basculer(90);
        assertEquals(droit.rotation()[4], droit.centrer(0.2, 0.5, true).rotation()[4], 1e-9);
        verifierCentre(Cadrage.NEUTRE.centrer(0.8, 0.35, false).pencher(37), 0.8, 0.35, 0);
        double[] pivot = Rotation.exponentielle(0.2, -0.7, 0.4);
        assertArrayEquals(droit.rotation(), Rotation.produit(droit.apres(pivot).rotation(), pivot), 1e-9);
    }

    private static void verifierCentre(Cadrage c, double u, double v, double latitude) {
        double lon = (u - 0.5) * 2 * Math.PI, lat = (v - 0.5) * Math.PI;
        assertArrayEquals(new double[]{0, Math.sin(latitude), Math.cos(latitude)}, Rotation.appliquer(c.rotation(),
                new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)}), 1e-9);
    }

    @Test
    void decoupeAutourDuCentreChoisi() {
        Mat masque = new Mat(200, 400, CV_8U, Scalar.BLACK);
        rectangle(masque, new Rect(90, 60, 250, 100), Scalar.WHITE, -1, LINE_8, 0);
        var rendu = new RenduSpherique.Resultat(masque, masque, 0);
        double[] id = Rotation.identite();
        for (boolean sansNoir : new boolean[]{true, false}) {
            Rect auto = SphereStitcher.cadre(rendu, sansNoir, Cadrage.NEUTRE);
            assertArrayEquals(new int[]{90, 60, 250, 100}, new int[]{auto.x(), auto.y(), auto.width(), auto.height()});
        }
        Rect sans = SphereStitcher.cadre(rendu, true, new Cadrage(id, id, true, false));
        assertArrayEquals(new int[]{90, 60, 220, 100}, new int[]{sans.x(), sans.y(), sans.width(), sans.height()});
        Rect deux = SphereStitcher.cadre(rendu, true, new Cadrage(id, id, true, true));
        assertArrayEquals(new int[]{90, 60, 220, 80}, new int[]{deux.x(), deux.y(), deux.width(), deux.height()});
        Rect tout = SphereStitcher.cadre(rendu, false, new Cadrage(id, id, true, true));
        assertArrayEquals(new int[]{60, 40, 280, 120}, new int[]{tout.x(), tout.y(), tout.width(), tout.height()});
    }

    @Test
    void retrouveLesAnglesDUnePosition() {
        for (Position p : List.of(new Position(120, 35, -70), new Position(-170, -80, 10), new Position(40, 90, 0), new Position(15, -90, 0))) {
            Position q = Position.depuis(p.rotation());
            assertArrayEquals(new double[]{p.azimut(), p.elevation(), p.roulis()},
                    new double[]{q.azimut(), q.elevation(), q.roulis()}, 1e-5);
        }
    }

    /** Clic simulé : une direction visible sur deux photos, avec une imprécision d'environ un pixel. */
    private AlignementSpherique.Manuel clic(int i, int j, double[] direction, Random hasard) {
        double[] couple = new double[4];
        int[] photo = {i, j};
        for (int k = 0; k < 2; k++) {
            double[] point = new double[3];
            assertTrue(new Projection(optique, orientations.get(photo[k]), 640, 480)
                    .projeter(direction[0], direction[1], direction[2], point));
            couple[2 * k] = (point[0] - 320 + hasard.nextGaussian()) / 640;
            couple[2 * k + 1] = (point[1] - 240 + hasard.nextGaussian()) / 640;
        }
        return new AlignementSpherique.Manuel(i, j, couple);
    }

    @Test
    void placeUnePhotoUnieGraceAuxPointsManuels() throws Exception {
        photographier(CLASSIQUE);
        int unie = 2, voisine = 1;                      // visées à 90° et 45° d'azimut
        photos.set(unie, new Mat(480, 640, CV_8UC3, new Scalar(230, 230, 230, 0)));
        SphereStitcher assembleur = new SphereStitcher();
        assertFalse(assembleur.caler(photos, false, MUET).alignement().utilisees().contains(unie));

        Random hasard = new Random(1);
        List<AlignementSpherique.Manuel> clics = new ArrayList<>();
        for (double[] p : new double[][]{{62, -20}, {66, 22}, {73, 2}}) {
            double lon = Math.toRadians(p[0]), lat = Math.toRadians(p[1]);
            clics.add(clic(voisine, unie, new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat),
                    Math.cos(lat) * Math.cos(lon)}, hasard));
        }
        assertFalse(assembleur.caler(photos, new int[photos.size()], clics.subList(0, 1), Map.of(), false, MUET)
                .alignement().utilisees().contains(unie), "un seul point ne suffit pas");

        var resultat = assembleur.caler(photos, new int[photos.size()], clics, Map.of(), false, MUET).alignement();
        assertTrue(resultat.utilisees().contains(unie));
        double[] repere = Rotation.produit(orientations.getFirst(), Rotation.transposee(resultat.rotations()[0]));
        double[] trouvee = Rotation.produit(repere, resultat.rotations()[unie]);
        for (int k = 0; k < 9; k++) assertEquals(orientations.get(unie)[k], trouvee[k], 0.012);
        for (double e : resultat.ecarts()) assertTrue(e < AlignementSpherique.ERREUR_SUSPECTE, "écart " + e);
    }

    /** Les points supprimés ne reviennent pas, et ceux qui restent suffisent au même calage. */
    @Test
    void seCaleSansLesPointsSupprimes() throws Exception {
        photographier(CLASSIQUE);
        SphereStitcher assembleur = new SphereStitcher();
        var avant = assembleur.caler(photos, false, MUET).alignement();
        double seuil = avant.communs().stream().mapToDouble(AlignementSpherique.Commun::ecart).sorted().skip(avant.communs().size() * 9L / 10).findFirst().orElseThrow();
        // Désignés dans l'autre sens et un peu décalés, comme après la relecture d'un projet sur un autre système.
        List<AlignementSpherique.Manuel> ecartes = avant.communs().stream().filter(c -> c.ecart() >= seuil).map(c -> new AlignementSpherique.Manuel(
                c.j(), c.i(), new double[]{c.couple()[2] + 1e-4, c.couple()[3], c.couple()[0], c.couple()[1] - 1e-4})).toList();
        var apres = assembleur.caler(photos, new int[photos.size()], List.of(), List.of(), ecartes, Map.of(), Map.of(), null, false, MUET).alignement();
        assertEquals(photos.size(), apres.utilisees().size());
        assertTrue(apres.communs().size() < avant.communs().size() && apres.communs().size() > avant.communs().size() / 2);
        for (var c : apres.communs())
            assertTrue(ecartes.stream().noneMatch(e -> e.i() == c.j() && e.j() == c.i() && Math.abs(e.couple()[0] - c.couple()[2]) < 2e-4
                    && Math.abs(e.couple()[1] - c.couple()[3]) < 2e-4 && Math.abs(e.couple()[2] - c.couple()[0]) < 2e-4), "un point supprimé est revenu");
        double[] repere = Rotation.produit(orientations.getFirst(), Rotation.transposee(apres.rotations()[0]));
        for (int i = 0; i < photos.size(); i++) {
            double[] trouvee = Rotation.produit(repere, apres.rotations()[i]);
            for (int k = 0; k < 9; k++) assertEquals(orientations.get(i)[k], trouvee[k], 0.012);
        }
    }

    /** Une seconde série prise avec la même tête : le ciel uni va là où il était dans la première. */
    @Test
    void placeUnePhotoUnieCommeDansUnAutreProjet() throws Exception {
        photographier(CLASSIQUE);
        int zenith = photos.size() - 2;
        photos.set(zenith, new Mat(480, 640, CV_8UC3, new Scalar(230, 230, 230, 0)));
        // Le modèle a son propre repère, et la tête n'est juste qu'à un degré près.
        double[] ailleurs = Rotation.exponentielle(0.3, -1.1, 0.2);
        Random hasard = new Random(3);
        Map<Integer, double[]> modele = new java.util.HashMap<>();
        for (int i = 0; i < photos.size(); i++)
            modele.put(i, Rotation.produit(ailleurs, Rotation.produit(orientations.get(i),
                    Rotation.exponentielle(0.01 * hasard.nextGaussian(), 0.01 * hasard.nextGaussian(), 0.01 * hasard.nextGaussian()))));
        SphereStitcher assembleur = new SphereStitcher();
        var place = assembleur.caler(photos, new int[photos.size()], List.of(), List.of(), List.of(), Map.of(), modele, null, false, MUET).alignement();
        assertEquals(java.util.Set.of(zenith), place.reprises());
        double[] repere = Rotation.produit(orientations.getFirst(), Rotation.transposee(place.rotations()[0]));
        assertTrue(Gabarit.ecart(orientations.get(zenith), Rotation.produit(repere, place.rotations()[zenith])) < Math.toRadians(3));

        // Des photos prises dans un autre ordre : mieux vaut ne rien placer que placer n'importe où.
        Map<Integer, double[]> melange = new java.util.HashMap<>();
        for (int i = 0; i < photos.size(); i++) melange.put(i, modele.get((i * 5 + 3) % photos.size()));
        assertFalse(assembleur.caler(photos, new int[photos.size()], List.of(), List.of(), List.of(), Map.of(), melange, null, false, MUET)
                .alignement().utilisees().contains(zenith));
    }

    @Test
    void placeUnePhotoUnieParSonOrientation() throws Exception {
        photographier(CLASSIQUE);
        int zenith = photos.size() - 2;
        photos.set(zenith, new Mat(480, 640, CV_8UC3, new Scalar(230, 230, 230, 0)));
        var alignement = new SphereStitcher().caler(photos, new int[photos.size()], List.of(), Map.of(zenith, new Position(10, 89, 0)), false, MUET)
                .alignement();
        assertTrue(alignement.utilisees().contains(zenith));
        double[] r = alignement.rotations()[zenith];
        assertEquals(-1, r[5], 0.01, "la photo doit viser le ciel (y vers le bas)");
    }

    /** Projeter la direction d'un pixel doit redonner ce pixel, quel que soit l'objectif. */
    @Test
    void projectionEtRayonSontInverses() {
        for (Objectif.Type type : Objectif.Type.values()) {
            Objectif o = new Objectif(type, 0.45, 0.05, -0.02, Objectif.SANS_CERCLE);
            Projection p = new Projection(o, Rotation.identite(), 1000, 800);
            double[] sortie = new double[3];
            for (int x = 5; x < 1000; x += 90)
                for (int y = 5; y < 800; y += 90) {
                    double[] d = o.rayon((x - 500) / 1000.0, (y - 400) / 1000.0);
                    assertTrue(p.projeter(d[0], d[1], d[2], sortie), type + " " + x + "," + y);
                    assertEquals(x, sortie[0], 0.05);
                    assertEquals(y, sortie[1], 0.05);
                }
        }
    }

    /** Un passant magenta ne figure que sur une des photos qui montrent l'endroit : le masque décide s'il apparaît, à toutes les tailles. */
    @Test
    void obeitAuxMasques() throws Exception {
        photographier(CLASSIQUE);
        rectangle(photos.getFirst(), new Rect(480, 180, 60, 120), new Scalar(255, 0, 255, 0), -1, LINE_8, 0);
        SphereStitcher assembleur = new SphereStitcher();
        var calage = assembleur.caler(photos, false, MUET);
        Masque vierge = Masque.vierge(640, 480);
        double k = vierge.largeur() / 640.0;
        Masque efface = vierge.peindre(510 * k, 200 * k, 510 * k, 280 * k, 65 * k, Masque.EFFACER);
        Masque garde = vierge.peindre(510 * k, 200 * k, 510 * k, 280 * k, 65 * k, Masque.GARDER);

        for (int largeur : new int[]{1024, 1536}) {
            double unite = largeur * largeur / 1024.0 / 1024;
            assertTrue(magentas(assembleur, SphereStitcher.masquer(calage, Map.of(0, garde), MUET), largeur) > 500 * unite);
            var sans = SphereStitcher.masquer(calage, Map.of(0, efface), MUET);
            assertEquals(0, magentas(assembleur, sans, largeur));
            assertEquals(0, SphereStitcher.nonRemplace(sans));
            // Le masque suit le panorama quand on change son centre.
            assertEquals(0, magentas(assembleur, SphereStitcher.orienter(sans, Rotation.exponentielle(0.3, 0.8, 0)), largeur));
        }

        // Peint sur toutes les photos, l'endroit n'est visible nulle part ailleurs : signalé, sans trou noir.
        Masque partout = vierge.peindre(0, 240, 800, 240, 2000, Masque.EFFACER);
        Map<Integer, Masque> tous = new java.util.HashMap<>();
        for (int i = 0; i < photos.size(); i++) tous.put(i, partout);
        var bouche = SphereStitcher.masquer(calage, tous, MUET);
        assertTrue(SphereStitcher.nonRemplace(bouche) > 0.9);
        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        try (var rendu = assembleur.dessiner(photos::get, tailles, bouche, 1024, MUET)) {
            assertTrue(rendu.couverture() > 0.999);
        }
    }

    private int magentas(SphereStitcher assembleur, SphereStitcher.Calage calage, int largeur) throws Exception {
        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        try (var rendu = assembleur.dessiner(photos::get, tailles, calage, largeur, MUET);
             org.bytedeco.javacpp.indexer.UByteIndexer p = rendu.image().createIndexer()) {
            int compte = 0;
            for (int y = 0; y < largeur / 2; y++)
                for (int x = 0; x < largeur; x++)
                    if (p.get(y, x, 0) > 235 && p.get(y, x, 1) < 20 && p.get(y, x, 2) > 235) compte++;
            return compte;
        }
    }

    @Test
    void reunitLesMasquesDUneMemeVue() {
        Masque vierge = Masque.vierge(4000, 3000);
        assertEquals(800, vierge.largeur());
        assertTrue(vierge.vide());
        Masque a = vierge.peindre(100, 100, 300, 100, 20, Masque.EFFACER), b = vierge.peindre(200, 100, 500, 100, 20, Masque.GARDER);
        assertTrue(vierge.vide(), "un masque ne change pas");
        Masque m = Masque.reunir(List.of(b, a));
        assertEquals(Masque.EFFACER, m.teinte(250 / 800.0, 100 / 600.0));
        assertEquals(Masque.GARDER, m.teinte(450 / 800.0, 100 / 600.0));
        assertEquals(Masque.RIEN, m.teinte(450 / 800.0, 300 / 600.0));
        assertTrue(a.peindre(0, 100, 800, 100, 30, Masque.RIEN).vide(), "la gomme enlève tout");
    }

    @Test
    void refuseDesPhotosSansZoneCommune() {
        photographier(CLASSIQUE);
        assertThrows(StitchException.class, () -> new SphereStitcher().caler(
                List.of(photos.get(0), photos.get(4)), false, MUET));
    }

    /** Fichier d'une caméra 360° : deux disques de 200° dos à dos, dont les capteurs sont tournés d'un quart de tour. */
    @Test
    void assembleUnDoubleFisheye(@TempDir Path dossier) throws Exception {
        photographier(CLASSIQUE);                       // sert seulement à obtenir la sphère artificielle
        SphereStitcher assembleur = new SphereStitcher();
        var modele = assembleur.caler(photos, false, MUET);
        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        Mat sphere = assembleur.dessiner(photos::get, tailles, modele, 2048, MUET).image();

        int cote = 1000;
        double f = 0.47 / Math.toRadians(100);
        Objectif[] optiques = {new Objectif(Objectif.Type.EQUIDISTANT, f, 0.02, 0, 0.47, 0.006, -0.004),
                new Objectif(Objectif.Type.EQUIDISTANT, 1.008 * f, 0.03, 0, 0.47, -0.005, 0.003)};
        double[][] poses = {Rotation.exponentielle(0, 0, Math.PI / 2),
                Rotation.produit(Rotation.exponentielle(0, Math.PI + 0.01, 0), Rotation.exponentielle(0, 0, -Math.PI / 2))};
        Mat double360 = new Mat(cote, 2 * cote, CV_8UC3, Scalar.BLACK);
        for (int k = 0; k < 2; k++) {
            Mat mx = new Mat(cote, cote, CV_32F), my = new Mat(cote, cote, CV_32F), vue = new Mat();
            FloatBuffer bx = mx.createBuffer(), by = my.createBuffer();
            for (int y = 0; y < cote; y++)
                for (int x = 0; x < cote; x++) {
                    double u = (x + 0.5) / cote - 0.5, v = (y + 0.5) / cote - 0.5;
                    boolean dedans = Math.hypot(u - optiques[k].dx(), v - optiques[k].dy()) < 0.47;
                    double[] d = Rotation.appliquer(poses[k], optiques[k].rayon(u, v));
                    bx.put(dedans ? (float) ((Math.atan2(d[0], d[2]) / (2 * Math.PI) + 0.5) * sphere.cols() - 0.5) : -9);
                    by.put(dedans ? (float) ((Math.asin(d[1]) / Math.PI + 0.5) * sphere.rows() - 0.5) : -9);
                }
            remap(sphere, vue, mx, my, INTER_LINEAR, BORDER_CONSTANT, Scalar.BLACK);
            vue.copyTo(new Mat(double360, new Rect(k * cote, 0, cote, cote)));
        }
        ImageService images = new ImageService();
        assertFalse(ImageService.estDoubleFisheye(sphere), "une sphère déjà assemblée n'est pas un double fisheye");
        Path fichier = dossier.resolve("camera.png");
        images.enregistrer(double360, fichier);

        List<Photo> moities = images.importer(fichier);
        assertEquals(2, moities.size());
        assertNotEquals(moities.get(0).id(), moities.get(1).id());
        try (Mat droite = images.charger(moities.get(1))) {
            assertEquals(cote, droite.cols());
        }
        var calage = assembleur.caler(moities.stream().map(Photo::reduite).toList(), new int[]{0, 1},
                List.of(), Map.of(), false, MUET);
        double[][] r = calage.alignement().rotations();
        double[] ecart = Rotation.produit(Rotation.transposee(Rotation.produit(Rotation.transposee(poses[0]), poses[1])),
                Rotation.produit(Rotation.transposee(r[0]), r[1]));
        double degres = Math.toDegrees(Math.acos(Math.min(1, (ecart[0] + ecart[4] + ecart[8] - 1) / 2)));
        assertTrue(degres < 0.5, "erreur d'orientation : " + degres);
        try (var rendu = assembleur.dessiner(i -> moities.get(i).reduite(), new int[][]{{cote, cote}, {cote, cote}},
                calage, 1024, MUET)) {
            assertTrue(rendu.couverture() > 0.995);
        }
    }

    /** Chaque vue existe en trois expositions : elles doivent être regroupées puis fusionnées. */
    @Test
    void fusionneLesExpositions() throws Exception {
        photographier(FISHEYE);
        List<Mat> toutes = new ArrayList<>();
        for (Mat photo : photos)
            for (double gain : new double[]{0.4, 1, 2.2}) {
                Mat exposee = new Mat();
                photo.convertTo(exposee, CV_8U, gain, 0);
                toutes.add(exposee);
            }
        SphereStitcher assembleur = new SphereStitcher();
        var calage = assembleur.caler(toutes, false, MUET);

        assertEquals(photos.size(), calage.piles().size());
        for (var pile : calage.piles()) {
            assertEquals(1, pile.reference() % 3, "l'exposition moyenne sert de référence");
            assertEquals(2, pile.autres().length);
            for (int autre : pile.autres()) assertEquals(pile.reference() / 3, autre / 3);
        }
        assertEquals(toutes.size(), calage.utilisees().size());
        assertEquals(photos.size(), calage.alignement().utilisees().size());
        assertEquals(FISHEYE.angleDeVue(), calage.alignement().objectif(0).angleDeVue(), 1);
        try (var rendu = assembleur.apercu(calage, Fenetre.Zone.ENTIERE, 1024, MUET)) {
            assertTrue(rendu.couverture() > 0.97);
        }
        // Chaque curseur agit sur sa famille de tons, et presque pas sur l'opposée.
        int reference = calage.piles().getFirst().reference();
        double[] neutre = moyennes(calage.reduites().get(reference), calage.reduites().get(reference));
        double[] clairs = moyennes(calage.reduites().get(reference),
                SphereStitcher.doser(calage, toutes, new Tons(-1, 0, 0)).reduites().get(reference));
        double[] fonces = moyennes(calage.reduites().get(reference),
                SphereStitcher.doser(calage, toutes, new Tons(0, 0, 1)).reduites().get(reference));
        assertTrue(clairs[1] < neutre[1] - 15, "tons clairs assombris : " + clairs[1] + " / " + neutre[1]);
        assertEquals(neutre[0], clairs[0], 2);
        assertTrue(fonces[0] > neutre[0] + 5, "tons foncés éclaircis : " + fonces[0] + " / " + neutre[0]);
        assertEquals(neutre[1], fonces[1], 2);

        // Sans variation d'exposition, rien n'est fusionné.
        assertTrue(assembleur.caler(photos, false, MUET).piles().isEmpty());
    }

    /** Six fisheyes et une rangée d'horizon à l'objectif classique, sans aucune métadonnée. */
    @Test
    void melangeDeuxObjectifs() throws Exception {
        photographier(FISHEYE);
        List<Mat> fisheyes = List.copyOf(photos);
        List<double[]> poses = List.copyOf(orientations);
        photos.clear();
        orientations.clear();
        photographier(CLASSIQUE);
        List<Mat> toutes = new ArrayList<>(fisheyes);
        toutes.addAll(photos.subList(0, 8));                // l'horizon ; même sphère, le tirage est identique
        List<double[]> vraies = new ArrayList<>(poses);
        vraies.addAll(orientations.subList(0, 8));

        var a = new SphereStitcher().caler(toutes, false, MUET).alignement();
        assertEquals(toutes.size(), a.utilisees().size());
        double[] monde = Rotation.produit(vraies.getFirst(), Rotation.transposee(a.rotations()[0]));
        for (int i = 0; i < toutes.size(); i++) {
            Objectif attendu = i < fisheyes.size() ? FISHEYE : CLASSIQUE;
            assertEquals(attendu.type() == Objectif.Type.RECTILIGNE, a.objectif(i).type() == Objectif.Type.RECTILIGNE, "photo " + i);
            assertEquals(attendu.angleDeVue(), a.objectif(i).angleDeVue(), 1.5, "photo " + i);
            double[] ecart = Rotation.produit(Rotation.transposee(vraies.get(i)), Rotation.produit(monde, a.rotations()[i]));
            assertTrue(ecart[0] + ecart[4] + ecart[8] > 1 + 2 * Math.cos(Math.toRadians(0.6)), "photo " + i);
        }
    }

    @Test
    void distingueLesObjectifsParLesMetadonnees(@TempDir Path dossier) throws Exception {
        ImageService images = new ImageService();
        Mat image = new Mat(60, 90, CV_8UC3, new Scalar(90, 120, 150, 0));
        List<String> optiques = new ArrayList<>();
        for (String modele : List.of("AAA", "BBB", "AAA")) {
            Path fichier = dossier.resolve(optiques.size() + ".jpg");
            images.enregistrer(image, fichier);
            // Segment EXIF minimal : un répertoire d'une seule entrée, le modèle de l'appareil (0x0110).
            byte[] tiff = ("II*\0\10\0\0\0\1\0" + "\20\1\2\0\4\0\0\0" + modele + "\0" + "\0\0\0\0")
                    .getBytes(StandardCharsets.ISO_8859_1);
            byte[] jpeg = Files.readAllBytes(fichier);
            var sortie = new java.io.ByteArrayOutputStream();
            sortie.write(jpeg, 0, 2);
            sortie.write(new byte[]{(byte) 0xFF, (byte) 0xE1, 0, (byte) (8 + tiff.length)});
            sortie.write("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1));
            sortie.write(tiff);
            sortie.write(jpeg, 2, jpeg.length - 2);
            Files.write(fichier, sortie.toByteArray());
            optiques.add(images.importer(fichier).getFirst().optique());
        }
        assertEquals(optiques.get(0), optiques.get(2));
        assertNotEquals(optiques.get(0), optiques.get(1));
    }

    /** L'EXIF oriente la recherche sans l'emporter sur les photos ; l'utilisateur, lui, décide. */
    @Test
    void tientCompteDeLObjectifAnnonce() throws Exception {
        photographier(CLASSIQUE);
        List<Mat> vues = photos.subList(0, 16);
        for (var indice : List.of(new IndiceObjectif(null, CLASSIQUE.focale(), false),
                new IndiceObjectif(Objectif.Type.EQUISOLIDE, 1.7 * CLASSIQUE.focale(), false))) {
            var a = new SphereStitcher().aligner(vues, new int[16], List.of(indice), List.of(), false, MUET);
            assertEquals(Objectif.Type.RECTILIGNE, a.objectif(0).type(), indice.toString());
            assertEquals(CLASSIQUE.angleDeVue(), a.objectif(0).angleDeVue(), 1.5, indice.toString());
        }
        var impose = IndiceObjectif.choisi(Objectif.Type.EQUISOLIDE, 0);
        assertNotEquals(Objectif.Type.RECTILIGNE, new SphereStitcher()
                .aligner(vues, new int[16], List.of(impose), List.of(), false, MUET).objectif(0).type());
    }

    /** Une seule photo par objectif : rien ne permet de mesurer chacun, sauf ce qu'on en sait d'avance. */
    @Test
    void utiliseLesFocalesConnuesDePhotosIsolees() throws Exception {
        photographier(FISHEYE);
        Mat large = photos.getFirst();
        photos.clear();
        photographier(CLASSIQUE);
        var a = new SphereStitcher().aligner(List.of(large, photos.getFirst()), new int[]{0, 1},
                List.of(IndiceObjectif.choisi(Objectif.Type.EQUISOLIDE, 36 * FISHEYE.focale()),
                        IndiceObjectif.choisi(Objectif.Type.RECTILIGNE, 36 * CLASSIQUE.focale())), List.of(), false, MUET);
        assertEquals(2, a.utilisees().size());
        assertEquals(FISHEYE.angleDeVue(), a.objectif(0).angleDeVue(), 6);       // deux photos fixent mal la focale
        assertEquals(CLASSIQUE.angleDeVue(), a.objectif(1).angleDeVue(), 2);
    }

    /** Mêmes photos en 8 et en 16 bits : même sphère, mais avec les nuances intermédiaires. */
    @Test
    void conserveLes16Bits() throws Exception {
        photographier(FISHEYE);
        List<Mat> fines = photos.stream().map(p -> {
            Mat f = new Mat();
            p.convertTo(f, CV_16U, 257, 0);
            return f;
        }).toList();
        SphereStitcher assembleur = new SphereStitcher();
        var calage = assembleur.caler(photos, false, MUET);
        int[][] tailles = photos.stream().map(p -> new int[]{p.cols(), p.rows()}).toArray(int[][]::new);
        try (var r8 = assembleur.dessiner(photos::get, tailles, calage, 1024, false, MUET);
             var r16 = assembleur.dessiner(fines::get, tailles, calage, 1024, true, MUET)) {
            assertEquals(CV_16UC3, r16.image().type());
            Mat ramenee = ImageService.en8Bits(r16.image()), ecart = new Mat(), arrondie = new Mat();
            absdiff(r8.image(), ramenee, ecart);
            assertTrue(mean(ecart).get(0) < 0.5, "écart moyen " + mean(ecart).get(0));
            ramenee.convertTo(arrondie, CV_16U, 257, 0);
            absdiff(r16.image(), arrondie, ecart);
            assertTrue(mean(ecart).get(0) > 20, "les 16 bits ne sont pas un simple 8 bits agrandi");
        }
    }

    /** Luminosité moyenne de {@code image} dans les zones foncées, puis claires, de {@code modele}. */
    private static double[] moyennes(Mat modele, Mat image) {
        Mat gris = new Mat(), valeurs = new Mat(), fonces = new Mat(), clairs = new Mat();
        cvtColor(modele, gris, COLOR_BGR2GRAY);
        cvtColor(image, valeurs, COLOR_BGR2GRAY);
        threshold(gris, fonces, 80, 255, THRESH_BINARY_INV);
        threshold(gris, clairs, 190, 255, THRESH_BINARY);
        return new double[]{mean(valeurs, fonces).get(0), mean(valeurs, clairs).get(0)};
    }
}
