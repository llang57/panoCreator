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
import java.util.EnumMap;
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
    private static final int COTE_AFFICHE = 2400;
    private static final int LARGEUR_VISIONNEUSE = 8192;

    private record Import(List<Photo> photos, List<String> refusees, int doublons) {
    }

    /**
     * @param fine    la même image en plus grand, pour le zoom ; null si {@code image} a déjà tous les détails
     * @param cadre   partie affichée du panorama entier : gauche, haut, largeur, hauteur, de 0 à 1
     * @param pleine  taille approximative de l'image enregistrée, en pixels
     * @param etendue largeur de la vue qui contiendrait toutes les photos, en degrés
     */
    private record Apercu(Image image, Image fine, Set<Integer> utilisees, Sphere sphere, double[] cadre, int[] pleine, double etendue, String message) {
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
                          MiseAPlat projection, List<PointControle> points, boolean simple, boolean recadrer) {

        Sphere(List<Photo> photos, SphereStitcher.Calage base, Cadrage cadrage, MiseAPlat projection,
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
    private final Map<ProjectionSortie, Double> reglages = new EnumMap<>(ProjectionSortie.class);   // ceux de départ n'y sont pas
    private boolean curseurAdapte;                        // le curseur change sans que l'utilisateur y touche
    private int[] taillePleine;
    private double etendue = 360;
    private Enregistrement dernierChoix = Enregistrement.parDefaut(Enregistrement.Format.JPEG);
    private Image imageDecoupee;                          // celle à laquelle s'appliquent les limites du dernier choix
    FenetreEnregistrement fenetreEnregistrement;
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
            reglages.clear();
            vue.centrer.setSelected(false);
            vue.reinitialiserTons();
            if (fenetrePoints != null) fenetrePoints.close();
            fenetrePoints = null;
            photosModifiees();
        });
        vue.recadrer.setOnAction(e -> actualiserApercu());
        vue.enregistrer.setOnAction(e -> preparerEnregistrement());
        vue.voir.setOnAction(e -> visualiserResultat());
        vue.ouvrirPanorama.setOnAction(e -> choisirPanorama());
        vue.setOnDragOver(this::survoler);
        vue.setOnDragDropped(this::deposer);
        vue.type.setOnAction(e -> actualiserApercu());
        vue.projection.setOnAction(e -> projectionChoisie());
        vue.reglage.valueProperty().addListener((o, avant, apres) -> projectionReglee(apres.doubleValue()));
        vue.reglage.valueChangingProperty().addListener((o, avant, apres) -> reglagesModifies());
        vue.reglage.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) reglageDeDepart();
        });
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
        vue.pointer = (u, v) -> {
            if (!vue.centrer.isSelected() || sphere == null || vue.orientation.isDisabled()) return;
            double[] point = sphere.projection.versRendu(cadreApercu[0] + cadreApercu[2] * u, cadreApercu[1] + cadreApercu[3] * v);
            cadrer(sphere.cadrage.centrer(point[0], point[1], vue.horizonDroit.isSelected()));
            vue.apercu.montrerEntiere();                  // le point choisi est désormais au milieu
        };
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
        vue.apercu.montrer(null, null);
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
        MiseAPlat pourPanorama = regler(projectionPanorama), pourSphere = regler(projectionSphere);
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
                    Photo p = selection.getFirst();               // le Stitcher travaille à l'échelle des photos reçues
                    double echelle = (double) p.largeur() / p.reduite().cols();
                    int[] pleine = {(int) (echelle * resultat.image().cols()), (int) (echelle * resultat.image().rows())};
                    return new Apercu(image, detaillee(resultat.image()), resultat.utilisees(), null, null, pleine, 360, "Le panorama est prêt à être enregistré."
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
        taillePleine = apercu.pleine();
        etendue = apercu.etendue();
        proposerProjections();
        reperes = sphere == null ? Map.of() : rotations(sphere.photos, sphere.base);
        vue.melangeur.setVisible(sphere != null && !sphere.calage.piles().isEmpty());
        Set<String> placees = apercu.utilisees().stream().map(i -> selection.get(i).id()).collect(Collectors.toSet());
        actualiserPoints(placees);
        vue.apercu.montrer(apercu.image(), apercu.fine());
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
        MiseAPlat mise = regler(choisie);
        double max = choisie.enLargeur() ? Math.min(Math.ceil(etendue), choisie.max) : choisie.max;
        if (vue.reglage.isValueChanging()) return;            // ne pas retirer le curseur des mains
        curseurAdapte = true;
        vue.presenterReglage(mise, max);
        curseurAdapte = false;
    }

    private MiseAPlat regler(ProjectionSortie type) {
        return new MiseAPlat(type, reglages.getOrDefault(type, type.depart));
    }

    private void projectionReglee(double valeur) {
        if (curseurAdapte || projection().directe()) return;
        reglages.put(projection(), valeur);
        reglagesModifies();
    }

    private void reglageDeDepart() {
        if (reglages.remove(projection()) == null) return;
        proposerProjections();
        reglagesModifies();
    }

    private void projectionChoisie() {
        ProjectionSortie choisie = vue.projection.getValue();
        if (choisie == null || choisie == projection()) return;
        if (vue.enSphere.get()) projectionSphere = choisie;
        else projectionPanorama = choisie;
        proposerProjections();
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
        return sphere == null || sphere.cadrage == cadrage && sphere.projection.equals(regler(projection()))
                && (sphere.base.piles().isEmpty() || sphere.base.tons().equals(vue.tons()));
    }

    private void reglagesModifies() {
        actualiserBoutons();
        attenteReglages.playFromStart();
    }

    /** Refait la fusion et le rendu, sans recaler les photos. */
    private void appliquerReglages() {
        if (reglageAJour() || exportEnCours || vue.clairs.isValueChanging() || vue.moyens.isValueChanging()
                || vue.fonces.isValueChanging() || vue.reglage.isValueChanging()) return;
        if (apercuEnCours != null) apercuEnCours.cancel(false);
        Sphere actuelle = sphere;
        Tons tons = vue.tons();
        Cadrage voulu = cadrage;
        MiseAPlat projection = regler(projection());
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
                                   Map<String, Position> placements, Cadrage cadrage, MiseAPlat projection,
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
        double perte = sphere.projection.perte(rendu.masque()), etendue = MiseAPlat.etendue(rendu.masque());
        int[] entiere = sphere.projection.taille(SphereStitcher.largeurExport(calage, tailles(sphere.photos)));
        try (var projete = sphere.projection.appliquer(rendu);
             Rect c = sphere.cadre(projete); Mat image = new Mat(projete.image(), c).clone()) {
            double l = projete.image().cols(), h = projete.image().rows();
            return new Apercu(affichable(image), detaillee(image), calage.utilisees(), sphere,
                    new double[]{c.x() / l, c.y() / h, c.width() / l, c.height() / h},
                    new int[]{(int) Math.round(entiere[0] * c.width() / l), (int) Math.round(entiere[1] * c.height() / h)}, etendue,
                    message(sphere, projete.couverture(), perte) + " " + optiques(calage));
        }
    }

    private static String message(Sphere sphere, double couverture, double perte) {
        if (sphere.simple)
            return "Le panorama est prêt à être enregistré." + (perte < 0.02 ? "" : " La projection « " + sphere.projection
                    + " » ne montre pas tout : il manque environ " + Math.round(100 * perte) + " % de la vue.");
        String vide = "les zones noires n'ont pas été photographiées ou pas raccordées.";
        return (couverture > 0.9999 ? "Sphère complète, prête à être enregistrée."
                : "Sphère couverte à " + Math.floor(couverture * 1000) / 10 + " % : " + vide)
                + (sphere.projection.planete() ? " « Choisir le centre » fait tourner la planète." : "");
    }

    /** Panorama simple que le Stitcher d'OpenCV ne sait pas traiter, ou à orienter ; null s'il convient. */
    private Apercu apercuSimpleSpherique(List<Photo> selection, List<IndiceObjectif> indices, boolean recadrer, boolean oriente, Cadrage cadrage,
                                         MiseAPlat projection, Map<String, double[]> anciens, Tons tons, boolean carte, Suivi suivi)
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
        try (Mat reduite = images.reduire(image, COTE_AFFICHE)) {
            return images.versImage(reduite);
        }
    }

    private Image detaillee(Mat image) {
        if (Math.max(image.cols(), image.rows()) <= COTE_AFFICHE) return null;
        try (Mat reduite = images.reduire(image, LARGEUR_APERCU)) {       // le Stitcher peut dépasser la taille d'une texture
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
            fenetrePoints = new FenetrePoints(vue.getScene().getWindow(), images, points, positions, liaison, () -> cadrage.rotation(), () -> {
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

    private final FenetrePoints.Liaison liaison = new FenetrePoints.Liaison() {
        @Override
        public List<FenetrePoints.Automatique> points(String a, String b) {
            return communs(a, b);
        }

        @Override
        public Report.Lien calage(Photo a, Photo b) {
            if (sphere == null) return null;
            int i = sphere.photos.indexOf(a), j = sphere.photos.indexOf(b);
            return i < 0 || j < 0 ? null : Report.parCalage(sphere.base.alignement(), i, j, a.reduite(), b.reduite());
        }
    };

    /** Points trouvés par le programme entre deux photos, dans le dernier calcul. */
    private List<FenetrePoints.Automatique> communs(String a, String b) {
        if (sphere == null) return List.of();
        List<String> ids = sphere.photos.stream().map(Photo::id).toList();
        int i = ids.indexOf(a), j = ids.indexOf(b);
        return sphere.base.alignement().communs().stream()
                .filter(c -> c.i() == i && c.j() == j || c.i() == j && c.j() == i).map(c -> {
                    double[] p = {c.couple()[0], c.couple()[1]}, q = {c.couple()[2], c.couple()[3]};
                    return c.i() == i ? new FenetrePoints.Automatique(p, q, c.ecart()) : new FenetrePoints.Automatique(q, p, c.ecart());
                }).toList();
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

    /** Demande le format, la taille et les limites de l'image, puis le nom du fichier. */
    private void preparerEnregistrement() {
        Image image = vue.apercu.getImage();
        Enregistrement d = dernierChoix;
        if (image != imageDecoupee)                          // les anciennes limites couperaient une autre image au hasard
            d = d.avec(Enregistrement.Limites.ENTIERES);
        boolean fine = sphere != null && photos.stream().anyMatch(Photo::fine);
        fenetreEnregistrement = new FenetreEnregistrement(vue.getScene().getWindow(), image, taillePleine, fine,
                photo360() && sphere.projection.directe(), d, choix -> {
            dernierChoix = choix;
            imageDecoupee = image;
            choisirDestination(choix);
        });
        fenetreEnregistrement.show();
    }

    private void choisirDestination(Enregistrement choix) {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle("Enregistrer le panorama");
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName((!photo360() ? "panorama." : sphere.projection.planete() ? "planete." : "sphere.")
                + choix.format().extensions.getFirst());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(choix.format().nom,
                choix.format().extensions.stream().map(x -> "*." + x).toList()));
        File fichier = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (fichier == null) return;

        Path voulue = fichier.toPath(), destination = avecExtension(voulue, choix.format());
        // Windows n'a demandé confirmation que pour le nom saisi.
        if (!destination.equals(voulue) && Files.exists(destination)) {
            vue.afficherStatut("Le fichier " + destination.getFileName() + " existe déjà : choisissez un autre nom.", true);
            return;
        }
        exporter(destination, choix);
    }

    /** Le type choisi l'emporte sur l'extension saisie. */
    static Path avecExtension(Path fichier, Enregistrement.Format format) {
        String extension = ImageService.extension(fichier), nom = fichier.getFileName().toString();
        if (format.extensions.contains(extension)) return fichier;
        boolean autreFormat = java.util.Arrays.stream(Enregistrement.Format.values()).anyMatch(f -> f.extensions.contains(extension));
        if (autreFormat) nom = nom.substring(0, nom.lastIndexOf('.'));
        return fichier.resolveSibling(nom + "." + format.extensions.getFirst());
    }

    void exporter(Path destination) {
        exporter(destination, Enregistrement.parDefaut(Enregistrement.Format.de(destination)));
    }

    void exporter(Path destination, Enregistrement choix) {
        if (photos.stream().anyMatch(p -> p.fichier().toAbsolutePath().equals(destination.toAbsolutePath()))) {
            vue.afficherStatut("Ce fichier est une de vos photos d'origine : choisissez un autre nom.", true);
            return;
        }
        List<Photo> selection = List.copyOf(photos);
        boolean recadrer = vue.recadrer.isSelected();
        boolean carte = vue.carteGraphique.isSelected();
        Sphere calee = sphere;
        Image affichee = vue.apercu.getImage();
        Task<String> tache = new Calcul<>() {
            @Override
            protected String call() throws Exception {
                CarteGraphique.activer(carte);
                if (calee != null)
                    return exporterSphere(calee, choix, destination, suivi());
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
                    Enregistrement.Limites limites = Reperage.reporter(choix.limites(), images.depuisImage(affichee), resultat.image());
                    Fichier ecrit = ecrire(resultat.image(), new Rect(0, 0, resultat.image().cols(), resultat.image().rows()),
                            resultat.champ(), choix.avec(limites), destination);
                    String ecartees = nomsEcartes(selection, resultat.utilisees());
                    return "Panorama enregistré : " + destination + " (" + ecrit + ")."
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

    /** Taille et champ visuel d'une image enregistrée ; champ null s'il est inconnu ou sans objet. */
    private record Fichier(int largeur, int hauteur, Champ champ) {
        @Override
        public String toString() {
            return largeur + " × " + hauteur + " pixels" + (champ == null ? "" : ", champ visuel " + champ);
        }
    }

    /** Applique les limites et la taille choisies à la partie {@code utile} de l'image, puis l'écrit. */
    private Fichier ecrire(Mat image, Rect utile, Champ champ, Enregistrement choix, Path destination) throws IOException {
        try (Rect dedans = choix.limites().dans(utile.width(), utile.height());
             Rect garde = new Rect(utile.x() + dedans.x(), utile.y() + dedans.y(), dedans.width(), dedans.height());
             Mat partie = new Mat(image, garde)) {
            int[] t = choix.reduire(garde.width(), garde.height());
            Champ place = champ == null ? null : champ.decouper(garde).reduire(t[0], t[1]);
            if (t[0] == garde.width() && t[1] == garde.height()) images.enregistrer(partie, place, choix, destination);
            else try (Mat reduite = images.redimensionner(partie, t[0], t[1])) {
                images.enregistrer(reduite, place, choix, destination);
            }
            return new Fichier(t[0], t[1], place);
        }
    }

    private static int[][] tailles(List<Photo> photos) {
        return photos.stream().map(p -> new int[]{p.largeur(), p.hauteur()}).toArray(int[][]::new);
    }

    private String exporterSphere(Sphere calee, Enregistrement choix, Path destination, Suivi suivi) throws IOException {
        RenduSpherique.Source source = i -> images.charger(calee.photos.get(i));
        boolean jpeg = choix.format() == Enregistrement.Format.JPEG;
        boolean fin = !jpeg && choix.seizeBits() && calee.photos.stream().anyMatch(Photo::fine);
        String profondeur = fin ? ", 16 bits par couleur)." : ").";
        var projection = calee.projection;
        var brut = spherique.dessiner(source, tailles(calee.photos), calee.calage, SphereStitcher.largeurMaxExport(), fin, suivi);
        if (!projection.directe()) suivi.etape("Mise à plat…", 0.93);
        try (var rendu = projection.appliquer(brut); Rect utile = calee.cadre(rendu)) {
            suivi.etape("Enregistrement…", 0.95);
            // Hors projection directe, pas de métadonnées 360° : les visionneuses déformeraient l'image.
            Champ champ = projection.directe() ? Champ.complet(rendu.image().cols(), rendu.image().rows()) : null;
            Fichier ecrit = ecrire(rendu.image(), utile, champ, choix, destination);
            if (!projection.directe())
                return "Image enregistrée : " + destination + " (projection « " + projection + " », " + ecrit + profondeur
                        + (calee.simple ? "" : " Pour une visionneuse 360°, choisissez la projection « "
                        + ProjectionSortie.EQUIRECTANGULAIRE + " ».");
            if (calee.simple) return "Panorama enregistré : " + destination + " (" + ecrit + profondeur;
            return "Photo sphérique enregistrée : " + destination + " (" + ecrit + profondeur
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
        vue.reglageProjection.setDisable(exportEnCours || vue.apercu.getImage() == null);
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
