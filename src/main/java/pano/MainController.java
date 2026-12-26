package pano;

import javafx.concurrent.Task;
import javafx.scene.image.Image;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.stage.FileChooser;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Relie la vue aux services. Les calculs passent un par un sur un thread de fond. */
class MainController {

    private static final int LARGEUR_APERCU = 4096;

    private record Import(List<Photo> photos, List<String> refusees) {
    }

    private record Apercu(Image image, Set<Integer> utilisees, Sphere sphere, String message) {
    }

    private final MainView vue;
    private final ImageService images;
    private final PanoramaStitcher assembleur;
    private final List<Photo> photos = new ArrayList<>();
    private final ExecutorService fond = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("assemblage").factory());

    /** Calage sphérique de l'aperçu affiché, réutilisé à l'export. */
    private record Sphere(List<Photo> photos, SphereStitcher.Calage calage) {
    }

    private final SphereStitcher spherique = new SphereStitcher();
    private Sphere sphere;
    private Task<?> apercuEnCours;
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
            photosModifiees();
        });
        vue.recadrer.setOnAction(e -> actualiserApercu());
        vue.enregistrer.setOnAction(e -> choisirDestination());
        vue.setOnDragOver(this::survoler);
        vue.setOnDragDropped(this::deposer);
        vue.type.setOnAction(e -> actualiserApercu());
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
            vue.carteGraphique.setText(tache.getValue().map(nom -> "Carte graphique : " + nom)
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

    void importer(List<Path> fichiers) {
        if (fichiers.isEmpty()) return;
        dernierDossier = fichiers.getFirst().toAbsolutePath().getParent().toFile();

        Task<Import> tache = new Task<>() {
            @Override
            protected Import call() {
                List<Photo> lues = new ArrayList<>();
                List<String> refusees = new ArrayList<>();
                for (int i = 0; i < fichiers.size(); i++) {
                    Path fichier = fichiers.get(i);
                    updateMessage("Lecture de " + fichier.getFileName() + "…");
                    updateProgress(i, fichiers.size());
                    try {
                        if (!ImageService.EXTENSIONS.contains(ImageService.extension(fichier)))
                            throw new IOException("Format non pris en charge");
                        lues.add(images.importer(fichier));
                    } catch (IOException | RuntimeException e) {
                        refusees.add(fichier.getFileName().toString());
                    }
                }
                return new Import(lues, refusees);
            }
        };
        tache.setOnSucceeded(e -> {
            importsEnCours--;
            for (Photo photo : tache.getValue().photos())
                if (photos.stream().noneMatch(p -> p.fichier().equals(photo.fichier()))) photos.add(photo);
            photosModifiees(tache.getValue().refusees());
        });
        tache.setOnFailed(e -> {
            importsEnCours--;
            echec(tache.getException());
        });
        importsEnCours++;
        lancer(tache);
    }

    private void photosModifiees() {
        photosModifiees(List.of());
    }

    private void photosModifiees(List<String> refusees) {
        avertissementImport = refusees.isEmpty() ? ""
                : " Fichiers ignorés (format non pris en charge ou illisible) : " + String.join(", ", refusees) + ".";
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
            vue.afficherStatut((photos.isEmpty()
                    ? "Ajoutez au moins deux photos qui se chevauchent."
                    : "Ajoutez encore au moins une photo.") + avertissementImport, !avertissementImport.isEmpty());
            return;
        }

        List<Photo> selection = List.copyOf(photos);
        boolean recadrer = vue.recadrer.isSelected();
        boolean enSphere = vue.type.getValue() == MainView.Type.SPHERE;
        boolean carte = vue.carteGraphique.isSelected();
        Task<Apercu> tache = new Task<>() {
            @Override
            protected Apercu call() throws Exception {
                CarteGraphique.activer(carte);
                if (enSphere) return apercuSpherique(selection, carte, suivi(this, this::updateMessage, this::updateProgress));
                updateMessage("Préparation de l'aperçu…");
                try (PointerScope memoire = new PointerScope()) {
                    var resultat = assembleur.assembler(selection.stream().map(Photo::reduite).toList(), recadrer);
                    Image image = images.versImage(images.reduire(resultat.image(), 4000));
                    return new Apercu(image, resultat.utilisees(), null, "Le panorama est prêt à être enregistré.");
                }
            }
        };
        tache.setOnSucceeded(e -> {
            detacherProgression();
            sphere = tache.getValue().sphere();
            vue.apercu.setImage(tache.getValue().image());
            String ecartees = nomsEcartes(selection, tache.getValue().utilisees());
            String message = tache.getValue().message() + (ecartees.isEmpty() ? ""
                    : " Photos non raccordées, absentes du panorama : " + ecartees + ".");
            vue.afficherStatut(message + avertissementImport, !ecartees.isEmpty() || !avertissementImport.isEmpty());
            actualiserBoutons();
        });
        tache.setOnFailed(e -> echec(tache.getException()));
        apercuEnCours = tache;
        lancer(tache);
    }

    private Apercu apercuSpherique(List<Photo> selection, boolean carte, Suivi suivi)
            throws StitchException, IOException {
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        var calage = spherique.caler(reduites, carte, (m, f) -> suivi.etape(m, 0.8 * f));
        int[][] tailles = reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
        var rendu = spherique.dessiner(reduites::get, tailles, calage, LARGEUR_APERCU,
                (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
        try (Mat image = rendu.image()) {
            String message = rendu.couverture() > 0.999 ? "Sphère complète, prête à être enregistrée."
                    : "Sphère couverte à " + (int) (rendu.couverture() * 100) + " % : les zones noires n'ont pas été photographiées ou pas raccordées.";
            var objectif = calage.alignement().objectif();
            message += " Optique détectée : %s, %.0f°.".formatted(objectif.type().libelle, objectif.angleDeVue());
            return new Apercu(images.versImage(image), calage.alignement().utilisees(), new Sphere(selection, calage), message);
        }
    }

    /** Transmet l'avancement à l'interface et interrompt le calcul si la tâche a été annulée. */
    private static Suivi suivi(Task<?> tache, Consumer<String> message, BiConsumer<Double, Double> progres) {
        return (texte, fraction) -> {
            if (tache.isCancelled()) throw new CancellationException();
            message.accept(texte);
            progres.accept(fraction, 1.0);
        };
    }

    // ---- Export ----

    private void choisirDestination() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle("Enregistrer le panorama");
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName(sphere == null ? "panorama.jpg" : "sphere.jpg");
        dialogue.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Image JPEG", "*.jpg", "*.jpeg"));
        // Les visionneuses 360° ne reconnaissent les sphères qu'en JPEG.
        if (sphere == null) dialogue.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Image PNG (sans perte)", "*.png"));
        File choix = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (choix == null) return;

        Path destination = choix.toPath();
        if (!(sphere == null ? List.of("jpg", "jpeg", "png") : List.of("jpg", "jpeg")).contains(ImageService.extension(destination))) {
            boolean png = dialogue.getSelectedExtensionFilter() != null
                    && dialogue.getSelectedExtensionFilter().getExtensions().contains("*.png");
            destination = destination.resolveSibling(destination.getFileName() + (png ? ".png" : ".jpg"));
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
        Task<String> tache = new Task<>() {
            @Override
            protected String call() throws Exception {
                CarteGraphique.activer(carte);
                if (calee != null)
                    return exporterSphere(calee, destination, suivi(this, this::updateMessage, this::updateProgress));
                try (PointerScope memoire = new PointerScope()) {
                    List<Mat> pleines = new ArrayList<>();
                    for (Photo photo : selection) {
                        updateMessage("Lecture de " + photo.fichier().getFileName() + "…");
                        updateProgress(pleines.size(), selection.size() + 1);
                        pleines.add(images.charger(photo.fichier()));
                    }
                    updateMessage("Assemblage en pleine résolution…");
                    updateProgress(-1, 1);
                    var resultat = assembleur.assembler(pleines, recadrer);
                    updateMessage("Enregistrement…");
                    images.enregistrer(resultat.image(), destination);

                    String ecartees = nomsEcartes(selection, resultat.utilisees());
                    return "Panorama enregistré : " + destination + " (" + resultat.image().cols() + " × "
                            + resultat.image().rows() + " pixels)."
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

    private String exporterSphere(Sphere calee, Path destination, Suivi suivi) throws IOException {
        int[][] tailles = calee.photos.stream().map(p -> new int[]{p.largeur(), p.hauteur()}).toArray(int[][]::new);
        RenduSpherique.Source source = i -> {
            Mat photo = images.charger(calee.photos.get(i).fichier());
            if (photo.cols() != tailles[i][0] || photo.rows() != tailles[i][1])
                throw new IOException("La photo a changé depuis son ajout : " + calee.photos.get(i).fichier());
            return photo;
        };
        var rendu = spherique.dessiner(source, tailles, calee.calage, SphereStitcher.largeurMaxExport(), suivi);
        try (Mat image = rendu.image()) {
            suivi.etape("Enregistrement…", 0.95);
            images.enregistrerSphere(image, destination);
            return "Photo sphérique enregistrée : " + destination + " (" + image.cols() + " × " + image.rows() + " pixels).";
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
        vue.vider.setDisable(exportEnCours || photos.isEmpty());
        vue.recadrer.setDisable(exportEnCours);
        vue.getTop().setDisable(exportEnCours);
        vue.enregistrer.setDisable(exportEnCours || importsEnCours > 0 || vue.apercu.getImage() == null);
    }

    private static String nomsEcartes(List<Photo> selection, Set<Integer> utilisees) {
        return IntStream.range(0, selection.size()).filter(i -> !utilisees.contains(i))
                .mapToObj(i -> selection.get(i).fichier().getFileName().toString())
                .collect(Collectors.joining(", "));
    }

    private File dossierInitial() {
        return dernierDossier != null && dernierDossier.isDirectory() ? dernierDossier : null;
    }
}
