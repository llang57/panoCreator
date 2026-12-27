package pano;

import javafx.animation.PauseTransition;
import javafx.concurrent.Task;
import javafx.scene.image.Image;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.stage.FileChooser;
import javafx.scene.control.Slider;
import javafx.util.Duration;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Relie la vue aux services. Les calculs passent un par un sur un thread de fond. */
class MainController {

    private static final int LARGEUR_APERCU = 4096;
    private static final int LARGEUR_VISIONNEUSE = 8192;

    private record Import(List<Photo> photos, List<String> refusees, int doublons) {
    }

    /** @param cadre partie affichée du panorama entier : gauche, haut, largeur, hauteur, de 0 à 1 */
    private record Apercu(Image image, Set<Integer> utilisees, Sphere sphere, double[] cadre, String message) {
    }

    private final MainView vue;
    private final ImageService images;
    private final PanoramaStitcher assembleur;
    private final List<Photo> photos = new ArrayList<>();
    /** Sur Mac Apple Silicon, le Stitcher d'OpenCV déborde de la pile ordinaire et arrête le programme. */
    private static final long PILE = 64L << 20;
    private final ExecutorService fond = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().stackSize(PILE).daemon().name("assemblage").factory());

    /**
     * Calage du moteur sphérique pour l'aperçu affiché, réutilisé à l'export.
     *
     * @param base   calage automatique
     * @param calage le même, tourné selon {@code cadrage}
     * @param simple panorama partiel à découper, et non photo 360°
     */
    private record Sphere(List<Photo> photos, SphereStitcher.Calage base, SphereStitcher.Calage calage, Cadrage cadrage,
                          ProjectionSortie projection, List<PointControle> points, boolean simple, boolean recadrer) {

        Sphere(List<Photo> photos, SphereStitcher.Calage base, Cadrage cadrage, ProjectionSortie projection,
               List<PointControle> points, boolean simple, boolean recadrer) {
            this(photos, base, cadrage == Cadrage.NEUTRE ? base : SphereStitcher.orienter(base, cadrage.rotation()),
                    cadrage, projection, points, simple, recadrer);
        }

        /** Partie à garder du rendu une fois projeté. */
        Rect cadre(RenduSpherique.Resultat projete) {
            return simple ? SphereStitcher.cadre(projete, recadrer, cadrage)
                    : new Rect(0, 0, projete.image().cols(), projete.image().rows());
        }
    }

    private final SphereStitcher spherique = new SphereStitcher();
    private Sphere sphere;
    private final List<PointControle> points = new ArrayList<>();
    private final Map<String, Position> positions = new HashMap<>();
    private Cadrage cadrage = Cadrage.NEUTRE;
    private double[] cadreApercu;
    /** Choix gardé séparément pour chaque type d'image : ils n'ont pas les mêmes projections. */
    private ProjectionSortie projectionPanorama = ProjectionSortie.SPHERIQUE, projectionSphere = ProjectionSortie.EQUIRECTANGULAIRE;
    private Map<String, double[]> reperes = Map.of();     // photos du dernier calage, pour garder l'orientation au suivant
    private boolean orientable;                           // panorama simple confié au moteur sphérique, seul orientable
    private FenetrePoints fenetrePoints;
    private final Map<String, IndiceObjectif> objectifsChoisis = new HashMap<>();
    private final Set<String> objectifsDemandes = new HashSet<>();
    FenetreObjectifs fenetreObjectifs;
    FenetreVisionneuse visionneuse;
    private Task<?> apercuEnCours;
    private final PauseTransition attenteReglages = new PauseTransition(Duration.millis(250));
    private int importsEnCours;
    private boolean exportEnCours;
    private String avertissementImport = "";
    private File dernierDossier;

    MainController(MainView vue, ImageService images, PanoramaStitcher assembleur) {
        this.vue = vue;
        this.images = images;
        this.assembleur = assembleur;

        vue.parcourir.setOnAction(e -> parcourir());
        vue.vider.setOnAction(e -> {
            photos.clear();
            cadrage = Cadrage.NEUTRE;
            orientable = false;
            projectionPanorama = ProjectionSortie.SPHERIQUE;
            projectionSphere = ProjectionSortie.EQUIRECTANGULAIRE;
            vue.centrer.setSelected(false);
            vue.reinitialiserTons();
            if (fenetrePoints != null) fenetrePoints.close();
            fenetrePoints = null;
            photosModifiees();
        });
        vue.recadrer.setOnAction(e -> actualiserApercu());
        vue.enregistrer.setOnAction(e -> choisirDestination());
        vue.voir.setOnAction(e -> visualiserResultat());
        vue.ouvrirPanorama.setOnAction(e -> choisirPanorama());
        vue.setOnDragOver(this::survoler);
        vue.setOnDragDropped(this::deposer);
        vue.type.setOnAction(e -> actualiserApercu());
        vue.projection.setOnAction(e -> projectionChoisie());
        vue.enSphere.addListener((o, avant, apres) -> proposerProjections());
        proposerProjections();
        vue.points.setOnAction(e -> ouvrirPoints());
        vue.objectifs.setOnAction(e -> ouvrirObjectifs(photos.stream().filter(p -> p.partie() == Photo.Partie.ENTIERE).toList(), false));
        for (Slider s : List.of(vue.clairs, vue.moyens, vue.fonces)) {
            s.valueProperty().addListener((o, avant, apres) -> reglagesModifies());
            s.valueChangingProperty().addListener((o, avant, apres) -> reglagesModifies());
        }
        attenteReglages.setOnFinished(e -> appliquerReglages());
        vue.centrer.setOnAction(e -> {
            if (vue.centrer.isSelected() && sphere == null) rendreOrientable();
        });
        vue.apercu.setOnMouseClicked(e -> {
            if (!vue.centrer.isSelected() || sphere == null || vue.orientation.isDisabled()) return;
            var zone = vue.apercu.getLayoutBounds();
            double[] point = sphere.projection.versRendu(cadreApercu[0] + cadreApercu[2] * e.getX() / zone.getWidth(),
                    cadreApercu[1] + cadreApercu[3] * e.getY() / zone.getHeight());
            cadrer(sphere.cadrage.centrer(point[0], point[1], vue.horizonDroit.isSelected()));
        });
        vue.pencherGauche.setOnAction(e -> cadrer(cadrage.pencher(-vue.pas.getValue())));
        vue.pencherDroite.setOnAction(e -> cadrer(cadrage.pencher(vue.pas.getValue())));
        vue.monter.setOnAction(e -> cadrer(cadrage.basculer(vue.pas.getValue())));
        vue.descendre.setOnAction(e -> cadrer(cadrage.basculer(-vue.pas.getValue())));
        vue.orientationNeutre.setOnAction(e -> {
            vue.centrer.setSelected(false);
            if (orientable) {
                orientable = false;
                cadrage = Cadrage.NEUTRE;
                actualiserApercu();
            } else cadrer(Cadrage.NEUTRE);
        });
        detecterCarteGraphique();
        photosModifiees();
    }

    /** En arrière-plan, car l'initialisation du pilote peut être lente. */
    private void detecterCarteGraphique() {
        Task<Optional<String>> tache = new Task<>() {
            @Override
            protected Optional<String> call() {
                return CarteGraphique.nom();
            }
        };
        tache.setOnSucceeded(e -> {
            boolean trouvee = tache.getValue().isPresent();
            vue.carteGraphique.setSelected(trouvee);
            vue.carteGraphique.setDisable(!trouvee);
            vue.carteGraphique.setText(tache.getValue().map(nom -> "Utiliser la carte graphique (" + nom + ")")
                    .orElse("Aucune carte graphique compatible"));
        });
        fond.execute(tache);
    }

    boolean peutFermer() {
        if (exportEnCours) vue.afficherStatut("Enregistrement en cours, merci de patienter…", false);
        return !exportEnCours;
    }

    void arreter() {
        fond.shutdownNow();
    }

    // ---- Importation ----

    private void survoler(DragEvent e) {
        if (e.getDragboard().hasFiles() && !exportEnCours) e.acceptTransferModes(TransferMode.COPY);
        e.consume();
    }

    private void deposer(DragEvent e) {
        boolean accepte = e.getDragboard().hasFiles() && !exportEnCours;
        if (accepte) importer(e.getDragboard().getFiles().stream().map(File::toPath).toList());
        e.setDropCompleted(accepte);
        e.consume();
    }

    private void parcourir() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle("Choisir les photos à assembler");
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter("Photos",
                ImageService.EXTENSIONS.stream().map(x -> "*." + x).toList()));
        List<File> choix = dialogue.showOpenMultipleDialog(vue.getScene().getWindow());
        if (choix != null) importer(choix.stream().map(File::toPath).toList());
    }

    void importer(List<Path> deposes) {
        if (deposes.isEmpty()) return;
        dernierDossier = deposes.getFirst().toAbsolutePath().getParent().toFile();

        Task<Import> tache = new Task<>() {
            @Override
            protected Import call() {
                List<Photo> lues = new ArrayList<>();
                List<String> refusees = new ArrayList<>();
                List<Path> fichiers = sansDoublonsRaw(deposes);
                for (int i = 0; i < fichiers.size(); i++) {
                    Path fichier = fichiers.get(i);
                    updateMessage("Lecture de " + fichier.getFileName() + "…");
                    updateProgress(i, fichiers.size());
                    try {
                        if (!ImageService.EXTENSIONS.contains(ImageService.extension(fichier)))
                            throw new IOException("Format non pris en charge");
                        lues.addAll(images.importer(fichier));
                    } catch (IOException | RuntimeException e) {
                        refusees.add(fichier.getFileName().toString());
                    }
                }
                return new Import(lues, refusees, deposes.size() - fichiers.size());
            }
        };
        tache.setOnSucceeded(e -> {
            importsEnCours--;
            for (Photo photo : tache.getValue().photos())
                if (photos.stream().noneMatch(p -> p.id().equals(photo.id()))) photos.add(photo);
            photosModifiees(tache.getValue().refusees());
            demanderObjectifs();
            if (tache.getValue().doublons() > 0) {
                avertissementImport += " " + tache.getValue().doublons() + " JPEG ou HEIC ignoré(s) : le RAW de même nom est utilisé.";
                if (photos.size() < 2) vue.afficherStatut("Ajoutez encore au moins une photo." + avertissementImport, false);
            }
        });
        tache.setOnFailed(e -> {
            importsEnCours--;
            echec(tache.getException());
        });
        importsEnCours++;
        lancer(tache);
    }

    /** Beaucoup d'appareils enregistrent chaque vue en RAW et en JPEG : la compter deux fois fausserait l'assemblage. */
    static List<Path> sansDoublonsRaw(List<Path> fichiers) {
        Set<String> raws = fichiers.stream().filter(ImageService::estRaw).map(MainController::sansExtension).collect(Collectors.toSet());
        return fichiers.stream().filter(f -> !List.of("jpg", "jpeg", "heic", "heif", "hif").contains(ImageService.extension(f))
                || !raws.contains(sansExtension(f))).toList();
    }

    private static String sansExtension(Path fichier) {
        String chemin = fichier.toAbsolutePath().toString().toLowerCase(java.util.Locale.ROOT);
        return chemin.substring(0, chemin.lastIndexOf('.'));
    }

    private void photosModifiees() {
        photosModifiees(List.of());
    }

    private void photosModifiees(List<String> refusees) {
        avertissementImport = refusees.isEmpty() ? ""
                : " Fichiers ignorés (format non pris en charge ou illisible) : " + String.join(", ", refusees) + ".";
        Set<String> presentes = photos.stream().map(Photo::id).collect(Collectors.toSet());
        points.removeIf(p -> !presentes.contains(p.photoA()) || !presentes.contains(p.photoB()));
        positions.keySet().retainAll(presentes);
        if (fenetrePoints != null && photos.size() < 2) fenetrePoints.close();
        vue.afficherPhotos(photos, photo -> {
            photos.remove(photo);
            photosModifiees();
        });
        actualiserApercu();
    }

    // ---- Aperçu ----

    private void actualiserApercu() {
        if (apercuEnCours != null) apercuEnCours.cancel(false);
        apercuEnCours = null;
        sphere = null;
        vue.apercu.setImage(null);
        actualiserBoutons();

        if (photos.size() < 2) {
            detacherProgression();
            vue.melangeur.setVisible(false);
            vue.orientation.setVisible(false);
            vue.afficherStatut((photos.isEmpty()
                    ? "Ajoutez au moins deux photos qui se chevauchent."
                    : "Ajoutez encore au moins une photo.") + avertissementImport, !avertissementImport.isEmpty());
            return;
        }

        vue.orientation.setVisible(true);
        List<Photo> selection = List.copyOf(photos);
        List<IndiceObjectif> indices = indices(selection);
        boolean recadrer = vue.recadrer.isSelected();
        MainView.Type type = vue.type.getValue();
        if (type != MainView.Type.AUTO) vue.enSphere.set(type == MainView.Type.SPHERE);
        boolean carte = vue.carteGraphique.isSelected();
        List<PointControle> choisis = List.copyOf(points);
        Map<String, Position> placements = Map.copyOf(positions);
        Cadrage voulu = cadrage;
        Map<String, double[]> anciens = Map.copyOf(reperes);
        ProjectionSortie pourPanorama = projectionPanorama, pourSphere = projectionSphere;
        boolean oriente = orientable || voulu != Cadrage.NEUTRE || !pourPanorama.directe();
        Tons tons = vue.tons();
        Task<Apercu> tache = new Calcul<>() {
            @Override
            protected Apercu call() throws Exception {
                CarteGraphique.activer(carte);
                boolean enSphere = type == MainView.Type.SPHERE || type == MainView.Type.AUTO
                        && (!choisis.isEmpty() || !placements.isEmpty() || estSphere(selection, indices, carte, suivi()));
                if (enSphere) return apercuSpherique(selection, indices, choisis, placements, voulu, pourSphere, anciens, tons, carte, suivi());
                Apercu special = apercuSimpleSpherique(selection, indices, recadrer, oriente, voulu, pourPanorama, anciens, tons, carte, suivi());
                if (special != null) return special;
                updateMessage("Préparation de l'aperçu…");
                updateProgress(-1, 1);
                try (PointerScope memoire = new PointerScope()) {
                    var resultat = assembleur.assembler(selection.stream().map(Photo::reduite).toList(), recadrer);
                    Image image = affichable(resultat.image());
                    return new Apercu(image, resultat.utilisees(), null, null, "Le panorama est prêt à être enregistré."
                            + (oriente ? " Son orientation et sa projection ne sont pas réglables : le calage précis de ces photos a échoué." : ""));
                }
            }
        };
        tache.setOnSucceeded(e -> {
            Sphere calee = tache.getValue().sphere();
            cadrage = calee == null ? Cadrage.NEUTRE : calee.cadrage;
            if (calee == null) {
                orientable = false;
                projectionPanorama = ProjectionSortie.SPHERIQUE;
                proposerProjections();
                vue.centrer.setSelected(false);
            }
            afficher(selection, tache.getValue());
        });
        tache.setOnFailed(e -> {
            actualiserPoints(Set.of());
            echec(tache.getException());
        });
        apercuEnCours = tache;
        lancer(tache);
    }

    private void afficher(List<Photo> selection, Apercu apercu) {
        detacherProgression();
        sphere = apercu.sphere();
        boolean enSphere = photo360();
        vue.enSphere.set(enSphere);
        cadreApercu = apercu.cadre();
        reperes = sphere == null ? Map.of() : rotations(sphere.photos, sphere.base);
        vue.melangeur.setVisible(sphere != null && !sphere.calage.piles().isEmpty());
        Set<String> placees = apercu.utilisees().stream().map(i -> selection.get(i).id()).collect(Collectors.toSet());
        actualiserPoints(placees);
        vue.apercu.setImage(apercu.image());
        String ecartees = nomsEcartes(selection, apercu.utilisees());
        String reconnu = vue.type.getValue() != MainView.Type.AUTO ? ""
                : enSphere ? "Photo sphérique 360° reconnue. " : "Panorama simple reconnu. ";
        String message = reconnu + apercu.message() + (ecartees.isEmpty() ? ""
                : " Photos non raccordées, absentes du panorama : " + ecartees + "."
                + (enSphere ? " Utilisez « Points de contrôle… », dans le menu Options, pour les placer." : ""));
        vue.afficherStatut(message + avertissementImport, !ecartees.isEmpty() || !avertissementImport.isEmpty());
        actualiserBoutons();
        if (!reglageAJour()) attenteReglages.playFromStart();      // réglage modifié pendant le calcul
    }

    // ---- Orientation de l'image ----

    private void cadrer(Cadrage nouveau) {
        cadrage = nouveau;
        if (sphere == null) rendreOrientable();
        else reglagesModifies();
    }

    /** Le Stitcher d'OpenCV impose son orientation : refait le panorama simple avec le moteur sphérique. */
    private void rendreOrientable() {
        orientable = true;
        actualiserApercu();
    }

    // ---- Projection ----

    private ProjectionSortie projection() {
        return vue.enSphere.get() ? projectionSphere : projectionPanorama;
    }

    private void proposerProjections() {
        ProjectionSortie choisie = projection();
        List<ProjectionSortie> possibles = vue.enSphere.get() ? ProjectionSortie.POUR_SPHERE : ProjectionSortie.POUR_PANORAMA;
        if (!vue.projection.getItems().equals(possibles)) {
            var action = vue.projection.getOnAction();
            vue.projection.setOnAction(null);                 // changer la liste n'est pas un choix de l'utilisateur
            vue.projection.getItems().setAll(possibles);
            vue.projection.setValue(choisie);
            vue.projection.setOnAction(action);
        } else vue.projection.setValue(choisie);
    }

    private void projectionChoisie() {
        ProjectionSortie choisie = vue.projection.getValue();
        if (choisie == null || choisie == projection()) return;
        if (vue.enSphere.get()) projectionSphere = choisie;
        else projectionPanorama = choisie;
        if (photos.size() < 2) return;
        if (sphere == null) rendreOrientable();
        else reglagesModifies();
    }

    private static Map<String, double[]> rotations(List<Photo> photos, SphereStitcher.Calage calage) {
        Map<String, double[]> r = new HashMap<>();
        for (int i : calage.alignement().utilisees()) r.put(photos.get(i).id(), calage.alignement().rotations()[i]);
        return r;
    }

    /** Un nouveau calage part d'un autre repère : compense, d'après une photo commune, pour garder la même image. */
    private static Cadrage reancrer(Cadrage cadrage, Map<String, double[]> anciens, List<Photo> photos,
                                    SphereStitcher.Calage calage, Set<String> placees) {
        if (cadrage == Cadrage.NEUTRE) return cadrage;
        for (int i : calage.alignement().utilisees()) {
            String id = photos.get(i).id();
            if (anciens.containsKey(id) && !placees.contains(id))
                return cadrage.apres(Rotation.produit(calage.alignement().rotations()[i], Rotation.transposee(anciens.get(id))));
        }
        return cadrage;
    }

    // ---- Dosage des expositions ----

    /** Faux tant que l'aperçu ne correspond pas aux curseurs, à l'orientation et à la projection. */
    private boolean reglageAJour() {
        return sphere == null || sphere.cadrage == cadrage && sphere.projection == projection()
                && (sphere.base.piles().isEmpty() || sphere.base.tons().equals(vue.tons()));
    }

    private void reglagesModifies() {
        actualiserBoutons();
        attenteReglages.playFromStart();
    }

    /** Refait la fusion et le rendu, sans recaler les photos. */
    private void appliquerReglages() {
        if (reglageAJour() || exportEnCours || vue.clairs.isValueChanging() || vue.moyens.isValueChanging()
                || vue.fonces.isValueChanging()) return;
        if (apercuEnCours != null) apercuEnCours.cancel(false);
        Sphere actuelle = sphere;
        Tons tons = vue.tons();
        Cadrage voulu = cadrage;
        ProjectionSortie projection = projection();
        Task<Apercu> tache = new Calcul<>() {
            @Override
            protected Apercu call() throws Exception {
                suivi().etape("Mise à jour de l'aperçu…", -1);
                List<Mat> reduites = actuelle.photos.stream().map(Photo::reduite).toList();
                return rendre(new Sphere(actuelle.photos, SphereStitcher.doser(actuelle.base, reduites, tons), voulu,
                        projection, actuelle.points, actuelle.simple, actuelle.recadrer), suivi());
            }
        };
        tache.setOnSucceeded(e -> afficher(actuelle.photos, tache.getValue()));
        tache.setOnFailed(e -> echec(tache.getException()));
        apercuEnCours = tache;
        lancer(tache);
    }

    // ---- Calcul de l'aperçu ----

    /** Reconnaît une photo sphérique à l'étendue que couvrent les photos raccordées. */
    private boolean estSphere(List<Photo> selection, List<IndiceObjectif> indices, boolean carte, Suivi suivi) {
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        try {
            var alignement = spherique.aligner(reduites, groupes(selection), indices, List.of(), carte, (m, f) -> suivi.etape(m, 0.5 * f));
            return SphereStitcher.couvreSphere(alignement, reduites);
        } catch (StitchException e) {
            return false;                             // le Stitcher donnera sa propre explication
        }
    }

    private Apercu apercuSpherique(List<Photo> selection, List<IndiceObjectif> indices, List<PointControle> choisis,
                                   Map<String, Position> placements, Cadrage cadrage, ProjectionSortie projection,
                                   Map<String, double[]> anciens, Tons tons, boolean carte, Suivi suivi)
            throws StitchException, IOException {
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        Map<String, Integer> rangs = new HashMap<>();
        for (int i = 0; i < selection.size(); i++) rangs.put(selection.get(i).id(), i);
        List<AlignementSpherique.Manuel> manuels = choisis.stream().map(p -> new AlignementSpherique.Manuel(
                rangs.get(p.photoA()), rangs.get(p.photoB()), new double[]{p.ua(), p.va(), p.ub(), p.vb()})).toList();
        Map<Integer, Position> parIndice = new HashMap<>();
        placements.forEach((fichier, position) -> parIndice.put(rangs.get(fichier), position));
        SphereStitcher.Calage calage;
        try {
            calage = spherique.caler(reduites, groupes(selection), indices, manuels, parIndice, carte, (m, f) -> suivi.etape(m, 0.8 * f));
        } catch (StitchException e) {
            if (indices.stream().noneMatch(IndiceObjectif::impose)) throw e;
            throw new StitchException(e.getMessage() + " Vérifiez aussi l'objectif indiqué dans le menu Options.");
        }
        calage = SphereStitcher.doser(calage, reduites, tons);
        return rendre(new Sphere(selection, calage, reancrer(cadrage, anciens, selection, calage, placements.keySet()),
                projection, choisis, false, false), (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
    }

    private Apercu rendre(Sphere sphere, Suivi suivi) throws IOException {
        var calage = sphere.calage;
        var rendu = spherique.apercu(calage, LARGEUR_APERCU, suivi);
        double perte = sphere.projection.perte(rendu.masque());
        try (var projete = sphere.projection.appliquer(rendu);
             Rect c = sphere.cadre(projete); Mat image = new Mat(projete.image(), c).clone()) {
            double l = projete.image().cols(), h = projete.image().rows();
            return new Apercu(affichable(image), calage.utilisees(), sphere,
                    new double[]{c.x() / l, c.y() / h, c.width() / l, c.height() / h},
                    message(sphere, projete.couverture(), perte) + " " + optiques(calage));
        }
    }

    private static String message(Sphere sphere, double couverture, double perte) {
        if (sphere.simple)
            return "Le panorama est prêt à être enregistré." + (perte < 0.02 ? "" : " La projection « " + sphere.projection
                    + " » ne peut pas tout montrer : il manque environ " + Math.round(100 * perte) + " % de la vue.");
        String vide = "les zones noires n'ont pas été photographiées ou pas raccordées.";
        return (couverture > 0.9999 ? "Sphère complète, prête à être enregistrée."
                : "Sphère couverte à " + Math.floor(couverture * 1000) / 10 + " % : " + vide)
                + (sphere.projection.planete() ? " « Choisir le centre » fait tourner la planète." : "");
    }

    /** Panorama simple que le Stitcher d'OpenCV ne sait pas traiter, ou à orienter ; null s'il convient. */
    private Apercu apercuSimpleSpherique(List<Photo> selection, List<IndiceObjectif> indices, boolean recadrer, boolean oriente, Cadrage cadrage,
                                         ProjectionSortie projection, Map<String, double[]> anciens, Tons tons, boolean carte, Suivi suivi)
            throws IOException {
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        SphereStitcher.Calage calage;
        try {
            var alignement = spherique.aligner(reduites, groupes(selection), indices, List.of(), carte, (m, f) -> suivi.etape(m, 0.8 * f));
            var piles = FusionExpositions.detecter(reduites, alignement);
            int vues = alignement.utilisees().size() - piles.stream().mapToInt(p -> p.autres().length).sum();
            boolean toutes = alignement.utilisees().size() == selection.size();
            boolean special = oriente || !piles.isEmpty() || toutes && alignement.optiques().size() > 1
                    || toutes && selection.stream().anyMatch(Photo::fine)      // le Stitcher ne connaît que les 8 bits
                    || alignement.optiques().stream().anyMatch(o -> o.type() != Objectif.Type.RECTILIGNE);
            if (!special || vues < 2) return null;
            calage = SphereStitcher.recentrer(spherique.completer(reduites, alignement, (m, f) -> suivi.etape(m, 0.8 * f)));
        } catch (StitchException e) {
            return null;                              // le Stitcher donnera sa propre explication
        }
        calage = SphereStitcher.doser(calage, reduites, tons);
        return rendre(new Sphere(selection, calage, reancrer(cadrage, anciens, selection, calage, Set.of()),
                projection, List.of(), true, recadrer), (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
    }

    /** Proche de la taille d'affichage : JavaFX réduit mal les grandes images, qui paraîtraient trop dures. */
    private Image affichable(Mat image) {
        try (Mat reduite = images.reduire(image, 2400)) {
            return images.versImage(reduite);
        }
    }

    private static String optiques(SphereStitcher.Calage calage) {
        List<String> noms = calage.alignement().optiques().stream()
                .map(o -> "%s, %.0f°".formatted(o.type().libelle, o.angleDeVue())).distinct().toList();
        return (noms.size() == 1 ? "Optique détectée : " : "Optiques détectées : ") + String.join(" ; ", noms) + "."
                + (calage.piles().isEmpty() ? "" : " Expositions fusionnées pour " + calage.piles().size() + " vue(s).");
    }

    /** Numérote les objectifs : même numéro pour les photos de même signature. */
    private static int[] groupes(List<Photo> photos) {
        List<String> signatures = photos.stream().map(Photo::optique).distinct().toList();
        return photos.stream().mapToInt(p -> signatures.indexOf(p.optique())).toArray();
    }

    /** Objectif présumé de chaque groupe, dans l'ordre de {@link #groupes} : la réponse de l'utilisateur, sinon l'EXIF. */
    private List<IndiceObjectif> indices(List<Photo> photos) {
        Map<String, IndiceObjectif> parOptique = new LinkedHashMap<>();
        for (Photo p : photos) parOptique.merge(p.optique(), p.indice(), (a, b) -> a.focaleConnue() ? a : b);
        parOptique.replaceAll((optique, lu) -> objectifsChoisis.getOrDefault(optique, lu));
        return List.copyOf(parOptique.values());
    }

    // ---- Objectif des photos ----

    /** Pose la question une seule fois par objectif, sans bloquer le calcul automatique. */
    private void demanderObjectifs() {
        List<Photo> muettes = photos.stream().filter(p -> p.partie() == Photo.Partie.ENTIERE && !p.indice().focaleConnue()
                && !objectifsDemandes.contains(p.optique())).toList();
        if (muettes.isEmpty() || photos.size() < 2) return;
        if (fenetreObjectifs != null && fenetreObjectifs.isShowing()) fenetreObjectifs.hide();
        ouvrirObjectifs(muettes, true);
        muettes.forEach(p -> objectifsDemandes.add(p.optique()));
    }

    private void ouvrirObjectifs(List<Photo> concernees, boolean question) {
        Map<String, List<Photo>> parOptique = concernees.stream()
                .collect(Collectors.groupingBy(Photo::optique, LinkedHashMap::new, Collectors.toList()));
        List<FenetreObjectifs.Groupe> groupes = parOptique.entrySet().stream().map(e -> {
            List<Photo> g = e.getValue();
            String nom = g.size() == 1 ? g.getFirst().nom()
                    : g.size() + " photos, de " + g.getFirst().nom() + " à " + g.getLast().nom();
            return new FenetreObjectifs.Groupe(e.getKey(), nom, g.getFirst().indice(), objectifsChoisis.get(e.getKey()));
        }).toList();
        fenetreObjectifs = new FenetreObjectifs(vue.getScene().getWindow(), groupes, question, this::choisirObjectifs);
        fenetreObjectifs.show();
    }

    private void choisirObjectifs(Map<String, IndiceObjectif> reponses) {
        Map<String, IndiceObjectif> avant = Map.copyOf(objectifsChoisis);
        reponses.forEach((optique, choix) -> {
            if (choix == null) objectifsChoisis.remove(optique);
            else objectifsChoisis.put(optique, choix);
        });
        if (!avant.equals(objectifsChoisis) && !exportEnCours) actualiserApercu();
    }

    /** Vrai si l'aperçu est une photo 360°, à enregistrer avec ses métadonnées. */
    private boolean photo360() {
        return sphere != null && !sphere.simple;
    }

    /** Tâche de fond qui affiche son avancement et s'interrompt si elle est annulée. */
    private abstract static class Calcul<T> extends Task<T> {
        final Suivi suivi() {
            return (texte, fraction) -> {
                if (isCancelled()) throw new CancellationException();
                updateMessage(texte);
                updateProgress(fraction, 1.0);
            };
        }
    }

    // ---- Points de contrôle ----

    private void ouvrirPoints() {
        if (fenetrePoints == null)
            fenetrePoints = new FenetrePoints(vue.getScene().getWindow(), images, points, positions, () -> cadrage.rotation(), () -> {
                fenetrePoints.afficherMessage("Calcul en cours…", false);
                fenetrePoints.appliquer.setDisable(true);
                actualiserApercu();
            });
        Set<String> placees = sphere == null ? Set.of() : sphere.calage.utilisees().stream()
                .map(i -> sphere.photos.get(i).id()).collect(Collectors.toSet());
        fenetrePoints.actualiser(photos, placees, ecarts());
        fenetrePoints.show();
        fenetrePoints.toFront();
    }

    private void actualiserPoints(Set<String> placees) {
        if (fenetrePoints == null || photos.size() < 2) return;
        fenetrePoints.appliquer.setDisable(false);
        fenetrePoints.actualiser(photos, placees, ecarts());
        List<String> restantes = photos.stream().filter(p -> !placees.contains(p.id()))
                .map(p -> p.nom()).toList();
        fenetrePoints.afficherMessage(placees.isEmpty() ? "Le calcul a échoué : voir le message de la fenêtre principale."
                : restantes.isEmpty() ? "Toutes les photos sont placées."
                : "Encore " + restantes.size() + " à placer : " + String.join(", ", restantes) + ".", !restantes.isEmpty());
    }

    /** Écart de chaque point manuel d'après le dernier calcul. */
    private Map<PointControle, Double> ecarts() {
        Map<PointControle, Double> ecarts = new HashMap<>();
        if (sphere != null)
            for (int i = 0; i < sphere.points.size(); i++) {
                double e = sphere.calage.alignement().ecarts()[i];
                if (!Double.isNaN(e)) ecarts.put(sphere.points.get(i), e);
            }
        return ecarts;
    }

    // ---- Visionneuse ----

    /** Refait le panorama à partir des photos réduites, plus finement que l'aperçu et sans attendre l'export. */
    private void visualiserResultat() {
        Sphere calee = sphere;
        List<Photo> selection = List.copyOf(photos);
        boolean recadrer = vue.recadrer.isSelected();
        visualiser("Visualisation du résultat", new Task<>() {
            @Override
            protected FenetreVisionneuse.Contenu call() throws Exception {
                if (calee == null) try (PointerScope memoire = new PointerScope()) {
                    var resultat = assembleur.assembler(selection.stream().map(Photo::reduite).toList(), recadrer);
                    return contenu(resultat.image(), resultat.champ());
                }
                try (var rendu = spherique.apercu(calee.calage, LARGEUR_VISIONNEUSE, (m, f) -> { })) {
                    Champ champ = Champ.complet(rendu.image().cols(), rendu.image().rows());
                    if (!calee.simple) return contenu(rendu.image(), champ);
                    try (Rect c = SphereStitcher.cadre(rendu, calee.recadrer, calee.cadrage); Mat image = new Mat(rendu.image(), c)) {
                        return contenu(image, champ.decouper(c));
                    }
                }
            }
        });
    }

    private void choisirPanorama() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle("Choisissez un panorama");
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter("Images", "*.jpg", "*.jpeg", "*.png", "*.tif", "*.tiff", "*.webp"));
        File choix = dialogue.showOpenDialog(vue.getScene().getWindow());
        if (choix != null) visualiser(choix.toPath());
    }

    void visualiser(Path fichier) {
        visualiser(fichier.getFileName().toString(), new Task<>() {
            @Override
            protected FenetreVisionneuse.Contenu call() throws Exception {
                try (Mat image = images.charger(fichier)) {
                    return contenu(image, ImageService.lireChamp(fichier));
                }
            }
        });
    }

    private void visualiser(String titre, Task<FenetreVisionneuse.Contenu> tache) {
        if (visionneuse == null)
            visionneuse = new FenetreVisionneuse(vue.getScene().getWindow(), this::visualiser);
        visionneuse.attendre(titre, tache);
        fond.execute(tache);
    }

    private FenetreVisionneuse.Contenu contenu(Mat image, Champ champ) {
        if (champ != null) return new FenetreVisionneuse.Contenu(images.panorama(image, champ), "");
        int l = image.cols(), h = image.rows();
        if (l == 2 * h) return new FenetreVisionneuse.Contenu(images.panorama(image, Champ.complet(l, h)), "");
        return new FenetreVisionneuse.Contenu(images.panorama(image, Champ.suppose(l, h)),
                "Ce fichier n'indique pas son champ visuel : les formes peuvent paraître déformées.");
    }

    // ---- Export ----

    private void choisirDestination() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle("Enregistrer le panorama");
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName(!photo360() ? "panorama.jpg" : sphere.projection.planete() ? "planete.jpg" : "sphere.jpg");
        boolean fine = sphere != null && photos.stream().anyMatch(Photo::fine);
        String profondeur = fine ? "16 bits, " : "";
        FileChooser.ExtensionFilter jpeg = new FileChooser.ExtensionFilter("Image JPEG", "*.jpg", "*.jpeg"),
                tiff = new FileChooser.ExtensionFilter("Image TIFF (" + profondeur + "pour la retouche)", "*.tif", "*.tiff"),
                png = new FileChooser.ExtensionFilter("Image PNG (" + profondeur + "sans perte)", "*.png");
        // Les visionneuses 360° ne reconnaissent les sphères qu'en JPEG.
        dialogue.getExtensionFilters().addAll(jpeg, tiff, png);
        File choix = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (choix == null) return;

        Path destination = choix.toPath();
        if (!List.of("jpg", "jpeg", "tif", "tiff", "png").contains(ImageService.extension(destination))) {
            FileChooser.ExtensionFilter choisi = dialogue.getSelectedExtensionFilter();
            destination = destination.resolveSibling(destination.getFileName() + (choisi == png ? ".png" : choisi == tiff ? ".tif" : ".jpg"));
            // Windows n'a demandé confirmation que pour le nom sans extension.
            if (Files.exists(destination)) {
                vue.afficherStatut("Le fichier " + destination.getFileName()
                        + " existe déjà : choisissez un autre nom.", true);
                return;
            }
        }
        exporter(destination);
    }

    void exporter(Path destination) {
        if (photos.stream().anyMatch(p -> p.fichier().toAbsolutePath().equals(destination.toAbsolutePath()))) {
            vue.afficherStatut("Ce fichier est une de vos photos d'origine : choisissez un autre nom.", true);
            return;
        }
        List<Photo> selection = List.copyOf(photos);
        boolean recadrer = vue.recadrer.isSelected();
        boolean carte = vue.carteGraphique.isSelected();
        Sphere calee = sphere;
        Task<String> tache = new Calcul<>() {
            @Override
            protected String call() throws Exception {
                CarteGraphique.activer(carte);
                if (calee != null)
                    return exporterSphere(calee, destination, suivi());
                try (PointerScope memoire = new PointerScope()) {
                    List<Mat> pleines = new ArrayList<>();
                    for (Photo photo : selection) {
                        updateMessage("Lecture de " + photo.nom() + "…");
                        updateProgress(pleines.size(), selection.size() + 1);
                        try (Mat pleine = images.charger(photo)) {
                            pleines.add(ImageService.en8Bits(pleine));
                        }
                    }
                    updateMessage("Assemblage en pleine résolution…");
                    updateProgress(-1, 1);
                    var resultat = assembleur.assembler(pleines, recadrer);
                    updateMessage("Enregistrement…");
                    Champ champ = resultat.champ();
                    if (champ != null && estJpeg(destination)) images.enregistrerJpeg(resultat.image(), champ, destination);
                    else images.enregistrer(resultat.image(), destination);

                    String ecartees = nomsEcartes(selection, resultat.utilisees());
                    return "Panorama enregistré : " + destination + " (" + resultat.image().cols() + " × "
                            + resultat.image().rows() + " pixels" + (champ == null ? "" : ", champ visuel " + champ) + ")."
                            + (ecartees.isEmpty() ? "" : " Photos non raccordées : " + ecartees + ".");
                }
            }
        };
        tache.setOnSucceeded(e -> {
            exportEnCours = false;
            detacherProgression();
            vue.afficherStatut(tache.getValue(), false);
            actualiserBoutons();
        });
        tache.setOnFailed(e -> {
            exportEnCours = false;
            echec(tache.getException());
        });
        avertissementImport = "";
        exportEnCours = true;
        actualiserBoutons();
        lancer(tache);
    }

    private static boolean estJpeg(Path fichier) {
        return List.of("jpg", "jpeg").contains(ImageService.extension(fichier));
    }

    private String exporterSphere(Sphere calee, Path destination, Suivi suivi) throws IOException {
        int[][] tailles = calee.photos.stream().map(p -> new int[]{p.largeur(), p.hauteur()}).toArray(int[][]::new);
        RenduSpherique.Source source = i -> images.charger(calee.photos.get(i));
        boolean jpeg = estJpeg(destination);
        boolean fin = !jpeg && calee.photos.stream().anyMatch(Photo::fine);
        String profondeur = fin ? ", 16 bits par couleur)." : ").";
        var projection = calee.projection;
        var brut = spherique.dessiner(source, tailles, calee.calage, SphereStitcher.largeurMaxExport(), fin, suivi);
        if (!projection.directe()) suivi.etape("Mise à plat…", 0.93);
        try (var rendu = projection.appliquer(brut)) {
            suivi.etape("Enregistrement…", 0.95);
            if (!projection.directe()) {
                // Sans métadonnées 360° : les visionneuses déformeraient cette image.
                try (Rect c = calee.cadre(rendu); Mat image = new Mat(rendu.image(), c).clone()) {
                    images.enregistrer(image, destination);
                    return "Image enregistrée : " + destination + " (projection « " + projection + " », "
                            + image.cols() + " × " + image.rows() + " pixels" + profondeur
                            + (calee.simple ? "" : " Pour une visionneuse 360°, choisissez la projection « "
                            + ProjectionSortie.EQUIRECTANGULAIRE + " ».");
                }
            }
            if (calee.simple) {
                try (Rect c = calee.cadre(rendu); Mat image = new Mat(rendu.image(), c).clone()) {
                    Champ champ = Champ.complet(rendu.image().cols(), rendu.image().rows()).decouper(c);
                    if (jpeg) images.enregistrerJpeg(image, champ, destination);
                    else images.enregistrer(image, destination);
                    return "Panorama enregistré : " + destination + " (" + image.cols() + " × " + image.rows()
                            + " pixels, champ visuel " + champ + profondeur;
                }
            }
            Mat image = rendu.image();
            if (jpeg) images.enregistrerJpeg(image, Champ.complet(image.cols(), image.rows()), destination);
            else images.enregistrer(image, destination);
            return "Photo sphérique enregistrée : " + destination + " (" + image.cols() + " × " + image.rows() + " pixels" + profondeur
                    + (jpeg ? "" : " Pour une visionneuse 360°, enregistrez aussi en JPEG.");
        }
    }

    // ---- Outils ----

    private void lancer(Task<?> tache) {
        vue.statut.getStyleClass().remove("erreur");
        vue.statut.textProperty().bind(tache.messageProperty());
        vue.progression.progressProperty().bind(tache.progressProperty());
        vue.progression.setVisible(true);
        fond.execute(tache);
        actualiserBoutons();
    }

    private void detacherProgression() {
        vue.statut.textProperty().unbind();
        vue.progression.progressProperty().unbind();
        vue.progression.setVisible(false);
    }

    private void echec(Throwable erreur) {
        detacherProgression();
        String message = switch (erreur) {
            case StitchException e -> e.getMessage();
            case OutOfMemoryError e -> "Mémoire insuffisante : essayez avec moins de photos ou des photos plus petites.";
            case java.nio.file.NoSuchFileException e -> "Fichier ou dossier introuvable : " + e.getFile();
            case java.nio.file.AccessDeniedException e -> "Accès refusé : " + e.getFile();
            case IOException e -> "Lecture ou écriture impossible. " + e.getMessage();
            default -> "Erreur inattendue : " + erreur;
        };
        erreur.printStackTrace();
        vue.afficherStatut(message + avertissementImport, true);
        actualiserBoutons();
    }

    private void actualiserBoutons() {
        vue.parcourir.setDisable(exportEnCours);
        vue.type.setDisable(exportEnCours);
        vue.projection.setDisable(exportEnCours || vue.apercu.getImage() == null);
        vue.points.setDisable(exportEnCours || photos.size() < 2);
        if (fenetrePoints != null && exportEnCours) fenetrePoints.close();
        vue.vider.setDisable(exportEnCours || photos.isEmpty());
        vue.objectifs.setDisable(exportEnCours || photos.stream().noneMatch(p -> p.partie() == Photo.Partie.ENTIERE));
        if (fenetreObjectifs != null && (exportEnCours || photos.isEmpty())) fenetreObjectifs.hide();
        vue.recadrer.setDisable(exportEnCours);
        vue.getTop().setDisable(exportEnCours);
        vue.enregistrer.setDisable(exportEnCours || importsEnCours > 0 || vue.apercu.getImage() == null
                || !reglageAJour());
        vue.voir.setDisable(vue.enregistrer.isDisable());
        vue.melangeur.setDisable(exportEnCours);
        vue.orientation.setDisable(exportEnCours || vue.apercu.getImage() == null);
        vue.orientationNeutre.setDisable(cadrage == Cadrage.NEUTRE && !orientable);
    }

    private static String nomsEcartes(List<Photo> selection, Set<Integer> utilisees) {
        return IntStream.range(0, selection.size()).filter(i -> !utilisees.contains(i))
                .mapToObj(i -> selection.get(i).nom())
                .collect(Collectors.joining(", "));
    }

    private File dossierInitial() {
        return dernierDossier != null && dernierDossier.isDirectory() ? dernierDossier : null;
    }
}
