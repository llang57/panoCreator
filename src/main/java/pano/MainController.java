package pano;

import static pano.Langue.t;

import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.scene.image.Image;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Slider;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.Region;
import javafx.stage.FileChooser;
import javafx.util.Duration;
import org.bytedeco.opencv.opencv_core.Mat;
import pano.Assemblage.Apercu;
import pano.Assemblage.Sphere;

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
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/** Relie la vue aux services. Les calculs passent un par un sur un thread de fond. */
class MainController {

    private static final int LARGEUR_VISIONNEUSE = 8192;

    private record Import(List<Photo> photos, List<String> refusees, int doublons) {
    }

    private final MainView vue;
    private final ImageService images;
    private final Assemblage assemblage;
    private final List<Photo> photos = new ArrayList<>();
    /** Sur Mac Apple Silicon, le Stitcher d'OpenCV déborde de la pile ordinaire et arrête le programme. */
    private static final long PILE = 64L << 20;
    private final ExecutorService fond = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().stackSize(PILE).daemon().name("assemblage").factory());

    private Apercu apercu;                                // celui qui est affiché
    private Sphere sphere;                                // le sien, null si le Stitcher l'a fait
    private final List<PointControle> points = new ArrayList<>();
    private final List<PointControle> pointsEcartes = new ArrayList<>();     // trouvés par le programme, supprimés par l'utilisateur
    private final Set<String> exclues = new HashSet<>();                     // photos gardées dans la liste mais pas utilisées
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
    private Grille grille;                                // indiquée par l'utilisateur ; null pour la reconnaître
    FenetreGrille fenetreGrille;
    private Map<String, double[]> gabarit = Map.of();     // places reprises d'un autre projet, pour les photos sans raccord
    private boolean orientable;                           // panorama simple confié au moteur sphérique, seul orientable
    FenetrePoints fenetrePoints;
    private final Map<String, Masque> masques = new HashMap<>();
    FenetreMasques fenetreMasques;
    private Couleurs couleurs = Couleurs.NEUTRE;
    FenetreCouleurs fenetreCouleurs;
    FenetreParametres fenetreParametres;
    /** Refait la fenêtre dans une autre langue ; fourni par le programme. */
    BooleanSupplier traduire = () -> false;
    private final List<double[]> murs = new ArrayList<>();     // suivis à la souris depuis que l'outil est choisi
    private final List<Tampon> tampons = new ArrayList<>();   // défauts recouverts
    private Retouche retouche;                            // du sol ; null si on n'y a pas touché
    FenetreLots fenetreLots;
    private volatile boolean arretLots;
    private final Map<String, IndiceObjectif> objectifsChoisis = new HashMap<>();
    private final Set<String> objectifsDemandes = new HashSet<>();
    FenetreObjectifs fenetreObjectifs;
    FenetreVisionneuse visionneuse;
    private Path fichierProjet;                           // null tant que le projet n'a pas de nom
    /** Nom du projet ouvert, montré dans le titre de la fenêtre ; vide s'il n'y en a pas. */
    final ReadOnlyStringWrapper nomProjet = new ReadOnlyStringWrapper("");
    private Properties projetEnregistre;                  // état du travail au dernier enregistrement du projet
    private int orientations, orientationsEnregistrees;   // numéro du dernier changement d'orientation demandé
    private int dernierNumero;

    /** Choix de l'utilisateur à un moment donné, avec les photos : elles peuvent avoir été retirées depuis. */
    private record Etape(Projet projet, List<Photo> photos, int orientation) {
        /** L'orientation est comparée par son numéro : un nouveau calage la réécrit autrement. */
        boolean semblable(Etape e) {
            return orientation == e.orientation && photos.equals(e.photos) && projet.memesChoix(e.projet);
        }
    }

    private final Historique<Etape> historique = new Historique<>(Etape::semblable);
    /** Regroupe en une étape les changements d'un même geste. */
    private final PauseTransition attenteHistorique = new PauseTransition(Duration.millis(300));
    private boolean projetOuvert;                         // le prochain aperçu est celui du projet : ses limites s'y appliquent
    private Task<?> apercuEnCours;
    private final PauseTransition attenteReglages = new PauseTransition(Duration.millis(250));
    /** Plus court que {@link #attenteReglages} et jamais repoussé : l'image suit le curseur. */
    private final PauseTransition attenteForme = new PauseTransition(Duration.millis(40));
    private boolean formeRelue;                           // les curseurs changent sans que l'utilisateur y touche
    private int importsEnCours;
    private boolean exportEnCours;
    private String avertissementImport = "";
    private File dernierDossier;

    /** Relie chaque commande de la vue aux services. */
    MainController(MainView vue, ImageService images, PanoramaStitcher assembleur) {
        this.vue = vue;
        this.images = images;
        this.assemblage = new Assemblage(images, assembleur);

        vue.parcourir.setOnAction(e -> parcourir());
        vue.vider.setOnAction(e -> {
            noterEtape();                                      // pas de question : « Annuler » ramène tout
            repartirDeZero();
            photosModifiees();
        });
        vue.recadrer.setOnAction(e -> actualiserApercu());
        vue.enregistrer.setOnAction(e -> preparerEnregistrement());
        vue.grille.setOnAction(e -> ouvrirGrille());
        vue.publier.setOnAction(e -> publier());
        vue.publierDetails.setOnAction(e -> publierDetails());
        vue.cube.setOnAction(e -> exporterCube());
        vue.lots.setOnAction(e -> ouvrirLots());
        vue.extraireSol.setOnAction(e -> extraireSol());
        vue.remettreSol.setOnAction(e -> remettreSol());
        vue.retirerSol.setOnAction(e -> {
            retouche = retouche.sansImage();
            reglagesModifies();
        });
        vue.ouvrirProjet.setOnAction(e -> choisirProjet());
        vue.enregistrerProjet.setOnAction(e -> enregistrerProjet());
        vue.enregistrerProjetSous.setOnAction(e -> enregistrerProjetSous());
        vue.reprendreReglages.setOnAction(e -> choisirModele());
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
        vue.masques.setOnAction(e -> ouvrirMasques());
        vue.objectifs.setOnAction(e -> ouvrirObjectifs(photos.stream().filter(p -> p.partie() == Photo.Partie.ENTIERE).toList(), false));
        for (Slider s : List.of(vue.clairs, vue.moyens, vue.fonces)) {
            s.valueProperty().addListener((o, avant, apres) -> reglagesModifies());
            s.valueChangingProperty().addListener((o, avant, apres) -> reglagesModifies());
        }
        attenteReglages.setOnFinished(e -> appliquerReglages());
        for (ToggleButton outil : List.of(vue.centrer, vue.tourner, vue.suivre)) outil.setOnAction(e -> {
            murs.clear();
            if (!outil.isSelected()) return;
            reposerOutils(outil);
            if (sphere == null) rendreOrientable();
        });
        vue.apercu.ligne = this::suivreMur;
        vue.couleurs.setOnAction(e -> ouvrirCouleurs());
        vue.carteGraphique.setOnAction(e -> Parametres.carteGraphique(vue.carteGraphique.isSelected()));
        vue.parametres.setOnAction(e -> {
            if (fenetreParametres == null) fenetreParametres = new FenetreParametres(vue.getScene().getWindow(), vue.carteGraphique, () -> vierge() && traduire.getAsBoolean());
            fenetreParametres.ouvrir();
        });
        vue.defaut.setOnAction(e -> {
            reposerOutils(null);
            entourer(true);
            if (sphere == null) rendreOrientable();
        });
        vue.terminerDefauts.setOnAction(e -> entourer(false));
        vue.ailleurs.setOnAction(e -> changerTampon(tampons.getLast().ailleurs()));
        vue.oterDefaut.setOnAction(e -> changerTampon(null));
        for (javafx.scene.control.Slider s : List.of(vue.largeurCopie, vue.hauteurCopie, vue.rotationCopie, vue.trapezeCopie)) {
            s.valueProperty().addListener((o, avant, apres) -> deformer());
            s.valueChangingProperty().addListener((o, avant, apres) -> actualiserBoutons());      // l'étape est notée au relâchement
        }
        vue.formeNeutre.setOnAction(e -> {
            vue.regler(Tampon.Forme.NEUTRE);
            deformer();
        });
        attenteForme.setOnFinished(e -> {
            if (apercuEnCours != null && apercuEnCours.isRunning()) attenteForme.play();          // laisser l'image précédente s'afficher
            else appliquerReglages();
        });
        vue.apercu.boucle = this::recouvrir;
        vue.apercu.glissement = this::glisser;
        vue.annuler.setOnAction(e -> annuler());
        vue.retablir.setOnAction(e -> retablir());
        attenteHistorique.setOnFinished(e -> noterEtape());
        vue.pointer = (u, v) -> {
            if (vue.apercu.entourant.get() && !tampons.isEmpty() && sphere != null && !exportEnCours)
                changerTampon(tampons.getLast().copier(apercu.pivot().vise(sphere.cadrage(), new double[]{u, v})));
            if (!vue.centrer.isSelected() || sphere == null || vue.orientation.isDisabled()) return;
            double[] point = sphere.projection().versRendu(cadreApercu[0] + cadreApercu[2] * u, cadreApercu[1] + cadreApercu[3] * v);
            cadrer(sphere.cadrage().centrer(point[0], point[1], vue.horizonDroit.isSelected()));
            vue.apercu.montrerEntiere();                  // le point choisi est désormais au milieu
        };
        vue.pencherGauche.setOnAction(e -> cadrer(cadrage.pencher(-vue.pas.getValue())));
        vue.pencherDroite.setOnAction(e -> cadrer(cadrage.pencher(vue.pas.getValue())));
        vue.monter.setOnAction(e -> cadrer(cadrage.basculer(vue.pas.getValue())));
        vue.descendre.setOnAction(e -> cadrer(cadrage.basculer(-vue.pas.getValue())));
        vue.orientationNeutre.setOnAction(e -> {
            reposerOutils(null);
            orientations = ++dernierNumero;
            if (orientable) {
                orientable = false;
                cadrage = Cadrage.NEUTRE;
                actualiserApercu();
            } else cadrer(Cadrage.NEUTRE);
        });
        detecterCarteGraphique();
        photosModifiees();
        historique.recommencer(etape());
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
            vue.carteGraphique.setSelected(trouvee && Parametres.carteGraphique());
            vue.carteGraphique.setDisable(!trouvee);
            vue.carteGraphique.setText(tache.getValue().map(nom -> t("Utiliser la carte graphique ({0})", nom))
                    .orElse(t("Aucune carte graphique compatible")));
        });
        fond.execute(tache);
    }

    /** Vrai si la fenêtre peut se fermer ; propose d'abord d'enregistrer le travail fait à la main. */
    boolean peutFermer() {
        return !exportEnCours && peutAbandonner();          // la ligne d'état montre déjà où en est l'enregistrement
    }

    /** Vrai si refaire la fenêtre ne ferait rien perdre. */
    private boolean vierge() {
        return photos.isEmpty() && importsEnCours == 0 && !exportEnCours && (fenetreLots == null || fenetreLots.travaux.isEmpty());
    }

    /** Arrête les calculs en cours. */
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
        dialogue.setTitle(t("Choisir les photos à assembler"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Photos"),
                ImageService.EXTENSIONS.stream().map(x -> "*." + x).toList()));
        List<File> choix = dialogue.showOpenMultipleDialog(vue.getScene().getWindow());
        if (choix != null) importer(choix.stream().map(File::toPath).toList());
    }

    /** Ajoute les photos déposées, ou ouvre le projet s'il y en a un parmi elles. */
    void importer(List<Path> deposes) {
        if (deposes.isEmpty()) return;
        Optional<Path> projet = deposes.stream().filter(f -> ImageService.extension(f).equals(Projet.EXTENSION)).findFirst();
        if (projet.isPresent()) {
            if (importsEnCours == 0 && peutAbandonner()) ouvrirProjet(projet.get());
            return;
        }
        dernierDossier = deposes.getFirst().toAbsolutePath().getParent().toFile();

        Task<Import> tache = new Task<>() {
            @Override
            protected Import call() {
                List<Photo> lues = new ArrayList<>();
                List<String> refusees = new ArrayList<>();
                List<Path> fichiers = sansDoublonsRaw(deposes);
                for (int i = 0; i < fichiers.size(); i++) {
                    Path fichier = fichiers.get(i);
                    updateMessage(t("Lecture de {0}…", fichier.getFileName()));
                    updateProgress(i, fichiers.size());
                    try {
                        if (!ImageService.EXTENSIONS.contains(ImageService.extension(fichier)))
                            throw new IOException(t("Format non pris en charge"));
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
                avertissementImport += t(" {0} JPEG ou HEIC ignoré(s) : le RAW de même nom est utilisé.", tache.getValue().doublons());
                if (photos.size() < 2) vue.afficherStatut(t("Ajoutez encore au moins une photo.{0}", avertissementImport), false);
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
                : t(" Fichiers ignorés (format non pris en charge ou illisible) : {0}.", String.join(", ", refusees));
        Set<String> presentes = photos.stream().map(Photo::id).collect(Collectors.toSet());
        for (List<PointControle> liste : List.of(points, pointsEcartes))
            liste.removeIf(p -> !presentes.contains(p.photoA()) || !presentes.contains(p.photoB()));
        exclues.retainAll(presentes);
        positions.keySet().retainAll(presentes);
        masques.keySet().retainAll(presentes);
        vue.afficherPhotos(photos, exclues, photo -> {
            photos.remove(photo);
            photosModifiees();
        }, (photo, oui) -> {
            if (oui) exclues.remove(photo.id());
            else exclues.add(photo.id());
            actualiserFenetres();
            actualiserApercu();
        });
        actualiserFenetres();
        actualiserApercu();
    }

    /** Photos importées, dans l'ordre de la bande. */
    List<Photo> photos() {
        return photos;
    }

    /** Photos qui servent au panorama. */
    private List<Photo> utiles() {
        return photos.stream().filter(p -> !exclues.contains(p.id())).toList();
    }

    private void actualiserFenetres() {
        List<Photo> utiles = utiles();
        if (fenetrePoints != null && utiles.size() < 2) fenetrePoints.close();
        if (fenetreMasques != null && utiles.size() < 2) fenetreMasques.close();
        else if (fenetreMasques != null) fenetreMasques.actualiser(utiles);
    }

    // ---- Projet ----

    private void repartirDeZero() {
        photos.clear();
        points.clear();
        pointsEcartes.clear();
        exclues.clear();
        positions.clear();
        masques.clear();
        reperes = gabarit = Map.of();
        grille = null;
        retouche = null;
        cadrage = Cadrage.NEUTRE;
        orientable = false;
        projectionPanorama = ProjectionSortie.SPHERIQUE;
        projectionSphere = ProjectionSortie.EQUIRECTANGULAIRE;
        reglages.clear();
        choisirCouleurs(Couleurs.NEUTRE);
        tampons.clear();
        reposerOutils(null);
        vue.reinitialiserTons();
        if (fenetrePoints != null) fenetrePoints.close();
        fenetrePoints = null;
        if (fenetreMasques != null) fenetreMasques.close();
        fenetreMasques = null;
        projetOuvert = false;
        nommerProjet(null);
        projetEnregistre = null;
        orientations = orientationsEnregistrees = ++dernierNumero;
    }

    private Projet projet() {
        Set<String> optiques = photos.stream().map(Photo::optique).collect(Collectors.toSet());
        Map<String, IndiceObjectif> objectifs = new HashMap<>(objectifsChoisis);
        objectifs.keySet().retainAll(optiques);
        boolean memeImage = vue.apercu.getImage() != null && apercu.image() == imageDecoupee;
        return new Projet(photos.stream().map(p -> new Projet.Reference(p.fichier(), p.partie())).toList(), vue.type.getValue(),
                List.copyOf(points), List.copyOf(pointsEcartes), Set.copyOf(exclues), Map.copyOf(positions), Map.copyOf(masques), objectifs, cadrage, reperes, orientable,
                projectionPanorama, projectionSphere, Map.copyOf(reglages), vue.tons(), vue.recadrer.isSelected(),
                memeImage ? dernierChoix : dernierChoix.avec(Enregistrement.Limites.ENTIERES), retouche, couleurs, List.copyOf(tampons), gabarit, grille);
    }

    /** Vrai s'il y a quelque chose à perdre : on ne demande rien à qui a seulement assemblé des photos. */
    boolean travailNonEnregistre() {
        if (photos.isEmpty()) return false;
        if (projetEnregistre == null)
            return !points.isEmpty() || !pointsEcartes.isEmpty() || !exclues.isEmpty() || !positions.isEmpty() || !masques.isEmpty() || cadrage != Cadrage.NEUTRE
                    || !couleurs.neutre() || !tampons.isEmpty() || grille != null || !gabarit.isEmpty() || retouche != null && retouche.posee();
        return orientations != orientationsEnregistrees || !projet().empreinte().equals(projetEnregistre);
    }

    private boolean peutAbandonner() {
        if (!travailNonEnregistre()) return true;
        ButtonType oui = new ButtonType(t("Enregistrer"), ButtonBar.ButtonData.YES), non = new ButtonType(t("Ne pas enregistrer"), ButtonBar.ButtonData.NO);
        Alert question = new Alert(Alert.AlertType.CONFIRMATION,
                t("Le projet garde vos points, vos masques et vos réglages, pour reprendre plus tard."), oui, non,
                new ButtonType(t("Annuler|renoncer"), ButtonBar.ButtonData.CANCEL_CLOSE));
        question.initOwner(vue.getScene().getWindow());
        question.setTitle("Pano Creator");
        question.setHeaderText(t("Enregistrer le projet avant de continuer ?"));
        question.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);      // sinon le texte est coupé à une ligne
        ButtonType reponse = question.showAndWait().orElse(null);
        return reponse == non || reponse == oui && enregistrerProjet();
    }

    private void nommerProjet(Path fichier) {
        fichierProjet = fichier;
        nomProjet.set(fichier == null ? "" : fichier.getFileName().toString().replaceFirst("\\." + Projet.EXTENSION + "$", ""));
    }

    private boolean enregistrerProjet() {
        return fichierProjet == null ? enregistrerProjetSous() : enregistrerProjet(fichierProjet);
    }

    private boolean enregistrerProjetSous() {
        FileChooser dialogue = dialogueProjet(t("Enregistrer le projet"));
        // À côté des photos : l'ensemble pourra être déplacé ou copié.
        Path dossier = fichierProjet != null ? fichierProjet.getParent() : photos.getFirst().fichier().toAbsolutePath().getParent();
        if (dossier != null && Files.isDirectory(dossier)) dialogue.setInitialDirectory(dossier.toFile());
        dialogue.setInitialFileName(fichierProjet == null ? "panorama." + Projet.EXTENSION : fichierProjet.getFileName().toString());
        File choix = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (choix == null) return false;
        Path fichier = choix.toPath();
        if (!ImageService.extension(fichier).equals(Projet.EXTENSION)) {
            fichier = fichier.resolveSibling(fichier.getFileName() + "." + Projet.EXTENSION);
            if (Files.exists(fichier)) {                     // Windows n'a demandé confirmation que pour le nom saisi
                annoncer(t("Le fichier {0} existe déjà : choisissez un autre nom.", fichier.getFileName()), true);
                return false;
            }
        }
        return enregistrerProjet(fichier);
    }

    /** Enregistre le projet ; faux si l'écriture a échoué. */
    boolean enregistrerProjet(Path fichier) {
        Projet projet = projet();
        try {
            projet.ecrire(fichier.toAbsolutePath());
        } catch (IOException | RuntimeException e) {
            e.printStackTrace();
            annoncer(t("Le projet n'a pas pu être enregistré dans {0}. Essayez un autre dossier.", fichier), true);
            return false;
        }
        nommerProjet(fichier.toAbsolutePath());
        projetEnregistre = projet.empreinte();
        orientationsEnregistrees = orientations;
        annoncer(t("Projet enregistré : {0}. Il ne contient pas les photos : gardez-les.", fichier), false);
        return true;
    }

    /** Pendant un calcul, la ligne d'état lui appartient. */
    private void annoncer(String message, boolean erreur) {
        if (!vue.statut.textProperty().isBound()) vue.afficherStatut(message, erreur);
        else if (erreur) {
            Alert alerte = new Alert(Alert.AlertType.ERROR, message);
            alerte.initOwner(vue.getScene().getWindow());
            alerte.setHeaderText(null);
            alerte.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
            alerte.show();
        }
    }

    private static FileChooser dialogueProjet(String titre) {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(titre);
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Projet PanoCreator"), "*." + Projet.EXTENSION));
        return dialogue;
    }

    private void choisirProjet() {
        FileChooser dialogue = dialogueProjet(t("Ouvrir un projet"));
        dialogue.setInitialDirectory(dossierInitial());
        File choix = dialogue.showOpenDialog(vue.getScene().getWindow());
        if (choix != null && peutAbandonner()) ouvrirProjet(choix.toPath());
    }

    /** Ouvre un projet à la place du travail en cours. */
    void ouvrirProjet(Path fichier) {
        Task<Assemblage.Ouvert> tache = new Calcul<>() {
            @Override
            protected Assemblage.Ouvert call() throws Exception {
                return assemblage.ouvrir(fichier, suivi());
            }
        };
        tache.setOnSucceeded(e -> {
            importsEnCours--;
            Assemblage.Ouvert lu = tache.getValue();
            reprendre(lu.projet(), lu.photos());
            dernierDossier = fichier.toAbsolutePath().getParent().toFile();
            // Sans toutes ses photos, le projet perdrait leurs réglages si on l'enregistrait au même endroit.
            if (lu.absentes().isEmpty()) nommerProjet(fichier.toAbsolutePath());
            projetEnregistre = projet().empreinte();
            if (lu.absentes().isEmpty()) return;
            avertissementImport = t(" Fichiers du projet introuvables : {0}. Remettez-les à côté du fichier du projet, puis rouvrez-le.", String.join(", ", lu.absentes()));
            if (photos.size() < 2) vue.afficherStatut(avertissementImport.strip(), true);
        });
        tache.setOnFailed(e -> {
            importsEnCours--;
            echec(tache.getException());
        });
        importsEnCours++;
        lancer(tache);
    }

    private void reprendre(Projet p, List<Photo> lues) {
        repartirDeZero();
        remettre(p, lues);
        projetOuvert = true;
        for (Photo photo : lues) objectifsDemandes.add(photo.optique());      // la question a déjà été posée
        dernierChoix = p.enregistrement();
        proposerProjections();
        photosModifiees();
        historique.recommencer(etape());
    }

    private void choisirModele() {
        FileChooser dialogue = dialogueProjet(t("Reprendre les réglages d'un projet"));
        dialogue.setInitialDirectory(dossierInitial());
        File choix = dialogue.showOpenDialog(vue.getScene().getWindow());
        if (choix == null) return;
        Projet modele;
        try {
            modele = Projet.lire(choix.toPath());
        } catch (IOException e) {
            e.printStackTrace();
            annoncer(e instanceof java.nio.file.FileSystemException ? Assemblage.expliquer(e) : e.getMessage(), true);
            return;
        }
        if (modele.masques().isEmpty() || modele.photos().size() != photos.size()) {
            reprendreReglages(modele, false);
            return;
        }
        ButtonType avec = new ButtonType(t("Avec les masques"), ButtonBar.ButtonData.YES), sans = new ButtonType(t("Sans les masques"), ButtonBar.ButtonData.NO);
        Alert question = new Alert(Alert.AlertType.CONFIRMATION, t("C'est utile si le trépied se trouve toujours au même endroit des photos, mais pas pour un passant."), avec, sans, new ButtonType(t("Annuler|renoncer"), ButtonBar.ButtonData.CANCEL_CLOSE));
        question.initOwner(vue.getScene().getWindow());
        question.setTitle("Pano Creator");
        question.setHeaderText(t("Reprendre aussi ce qui est peint sur les photos ?"));
        question.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        ButtonType reponse = question.showAndWait().orElse(null);
        if (reponse == avec || reponse == sans) reprendreReglages(modele, reponse == avec);
    }

    /** Applique aux photos présentes les réglages d'un autre projet ; « Annuler » ramène les précédents. */
    void reprendreReglages(Projet modele, boolean avecMasques) {
        if (photos.isEmpty() || exportEnCours || importsEnCours > 0) return;
        noterEtape();
        Projet p = projet().selon(modele, photos, avecMasques);
        remettre(p, List.copyOf(photos));
        orientations = ++dernierNumero;
        dernierChoix = p.enregistrement();
        projetOuvert = true;                                   // ses limites s'appliquent au prochain aperçu
        objectifsDemandes.addAll(p.objectifs().keySet());
        proposerProjections();
        if (fenetreMasques != null) fenetreMasques.oublierTraits();
        photosModifiees();
        avertissementImport = modele.ecartDeNombre(photos.size());
    }

    /** Remet tous les choix, sans rien recalculer. */
    private void remettre(Projet p, List<Photo> lues) {
        photos.clear();
        points.clear();
        pointsEcartes.clear();
        exclues.clear();
        positions.clear();
        masques.clear();
        reglages.clear();
        vue.type.setValue(p.type());
        vue.recadrer.setSelected(p.recadrer());
        vue.regler(p.tons());
        projectionPanorama = p.projectionPanorama();
        projectionSphere = p.projectionSphere();
        reglages.putAll(p.reglages());
        orientable = p.orientable();
        cadrage = p.cadrage();
        reperes = p.reperes();
        gabarit = p.gabarit();
        grille = p.grille();
        // Annuler la pose ne doit pas faire oublier l'endroit d'où vient l'image du sol.
        retouche = p.retouche() != null || retouche == null ? p.retouche() : retouche.sansImage();
        photos.addAll(lues);
        points.addAll(p.points());
        pointsEcartes.addAll(p.ecartes());
        exclues.addAll(p.exclues());
        positions.putAll(p.positions());
        masques.putAll(p.masques());
        choisirCouleurs(p.couleurs());
        tampons.clear();
        tampons.addAll(p.tampons());
        for (Photo photo : lues) objectifsChoisis.remove(photo.optique());
        objectifsChoisis.putAll(p.objectifs());
    }

    // ---- Annuler et rétablir ----

    private Etape etape() {
        return new Etape(projet(), List.copyOf(photos), orientations);
    }

    private void noterEtape() {
        if (vue.clairs.isValueChanging() || vue.moyens.isValueChanging() || vue.fonces.isValueChanging() || vue.reglage.isValueChanging() || vue.deformationEnCours()
                || fenetreCouleurs != null && fenetreCouleurs.enMouvement()) return;
        historique.noter(etape());
        actualiserHistorique();
    }

    private void actualiserHistorique() {
        boolean occupe = exportEnCours || importsEnCours > 0;
        vue.annuler.setDisable(occupe || !historique.peutAnnuler());
        vue.retablir.setDisable(occupe || !historique.peutRetablir());
    }

    private void annuler() {
        noterEtape();                                          // un changement tout récent n'est pas encore noté
        if (historique.peutAnnuler()) revenir(historique.annuler());
    }

    private void retablir() {
        noterEtape();
        if (historique.peutRetablir()) revenir(historique.retablir());
    }

    private void revenir(Etape e) {
        Projet p = e.projet, actuel = projet();
        murs.clear();
        if (vue.apercu.getImage() != null && e.orientation == orientations && e.photos.equals(photos) && p.avec(couleurs).memesChoix(actuel)) {
            choisirCouleurs(p.couleurs());                     // rien d'autre n'a changé : inutile de recalculer
            montrerApercu(true);
            actualiserBoutons();
            return;
        }
        boolean sansRecaler = sphere != null && e.photos.equals(photos) && p.memeCalage(actuel);
        Map<String, double[]> affiches = reperes;
        remettre(p, e.photos);
        orientations = e.orientation;
        if (sansRecaler) {
            double[] pivot = Assemblage.pivot(p.reperes(), sphere.photos(), sphere.base(), positions.keySet());
            cadrage = Assemblage.reancrer(p.cadrage(), pivot);
            retouche = Assemblage.reancrer(retouche, pivot);
            tampons.clear();
            tampons.addAll(Assemblage.reancrer(p.tampons(), pivot));
            reperes = affiches;
        }
        proposerProjections();
        if (fenetreMasques != null) {
            fenetreMasques.oublierTraits();
            if (utiles().size() >= 2) fenetreMasques.actualiser(utiles());
        }
        if (sansRecaler) reglagesModifies();
        else photosModifiees();
    }

    // ---- Aperçu ----

    private void actualiserApercu() {
        if (apercuEnCours != null) apercuEnCours.cancel(false);
        apercuEnCours = null;
        sphere = null;
        murs.clear();                                          // leur repère ne sera plus celui des photos
        vue.apercu.montrer(null, null);
        vue.enPlat.set(vue.type.getValue() == MainView.Type.PLAT);
        actualiserBoutons();

        if (utiles().size() < 2) {
            detacherProgression();
            vue.melangeur.setVisible(false);
            montrerOutils(false);
            vue.afficherStatut((photos.size() >= 2 ? t("Gardez au moins deux photos cochées.") : photos.isEmpty()
                    ? t("Ajoutez au moins deux photos qui se chevauchent.")
                    : t("Ajoutez encore au moins une photo.")) + avertissementImport, !avertissementImport.isEmpty());
            return;
        }

        montrerOutils(!vue.enPlat.get());
        MainView.Type type = vue.type.getValue();
        if (type != MainView.Type.AUTO) vue.enSphere.set(type == MainView.Type.SPHERE);
        Assemblage.Demande demande = demande();
        Task<Apercu> tache = new Calcul<>() {
            @Override
            protected Apercu call() throws Exception {
                return assemblage.calculer(demande, suivi());
            }
        };
        tache.setOnSucceeded(e -> {
            Sphere calee = tache.getValue().sphere();
            cadrage = calee == null ? Cadrage.NEUTRE : calee.cadrage();
            if (calee != null && !calee.simple()) retouche = calee.retouche();
            if (calee == null) {
                orientable = false;
                projectionPanorama = ProjectionSortie.SPHERIQUE;
                proposerProjections();
                historique.corriger(etape());                  // sinon annuler ramènerait la projection impossible
                reposerOutils(null);
            }
            afficher(demande.photos(), tache.getValue());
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
        this.apercu = apercu;
        sphere = apercu.sphere();
        if (projetOuvert) imageDecoupee = apercu.image();
        projetOuvert = false;
        if (fenetreMasques != null) fenetreMasques.message.setText(apercu.message().contains(t(Assemblage.RESTE)) ? t(Assemblage.RESTE) : "");
        boolean enSphere = photo360();
        vue.enSphere.set(enSphere);
        vue.enPlat.set(apercu.plat() != null);
        montrerOutils(apercu.plat() == null);
        cadreApercu = apercu.cadre();
        taillePleine = apercu.pleine();
        etendue = apercu.etendue();
        proposerProjections();
        reperes = sphere == null ? Map.of() : Assemblage.rotations(sphere.photos(), sphere.base());
        // Le calcul a trouvé l'endroit à copier ; un défaut entouré entre-temps attend le suivant.
        if (sphere != null) tampons.replaceAll(t -> sphere.tampons().contains(t) ? sphere.tampons().get(sphere.tampons().indexOf(t)) : t);
        vue.melangeur.setVisible(sphere != null && !sphere.calage().piles().isEmpty());
        Set<String> placees = apercu.utilisees().stream().map(i -> selection.get(i).id()).collect(Collectors.toSet());
        actualiserPoints(placees);
        montrerApercu(true);
        montrerTampon();
        String ecartees = Assemblage.nomsEcartes(selection, apercu.utilisees());
        String reconnu = vue.type.getValue() != MainView.Type.AUTO ? ""
                : enSphere ? t("Photo sphérique 360° reconnue. ") : apercu.plat() != null ? t("Surface plate reconnue. ") : t("Panorama simple reconnu. ");
        Grille suivie = sphere == null ? null : sphere.calage().alignement().grille();
        String disposition = grille == null || sphere == null ? "" : suivie == null ? t(" La grille indiquée ne correspond pas à ces photos : le programme s'en est passé.")
                : t(" Les photos suivent bien la grille de {0} × {1}.", suivie.colonnes(), suivie.rangees());
        String message = reconnu + apercu.message() + disposition + (ecartees.isEmpty() ? ""
                : t(" Photos non raccordées, absentes du panorama : {0}.{1}", ecartees, (apercu.plat() != null ? "" : t(" Utilisez « Points de contrôle… », dans le menu Options, pour les placer."))));
        if (murs.size() == 1) message += t(" Si d'autres murs penchent encore, suivez-en un deuxième, loin du premier.");
        vue.afficherStatut(message + avertissementImport, !ecartees.isEmpty() || !avertissementImport.isEmpty());
        actualiserBoutons();
        if (!reglageAJour()) attenteReglages.playFromStart();      // réglage modifié pendant le calcul
    }

    // ---- Orientation de l'image ----

    private void cadrer(Cadrage nouveau) {
        cadrage = nouveau;
        orientations = ++dernierNumero;
        if (sphere == null) rendreOrientable();
        else reglagesModifies();
    }

    /** Montre tout de suite l'effet du geste ; l'assemblage n'est refait qu'à la fin. */
    private void glisser(double[] a, double[] b, Pivot.Geste geste, boolean fini) {
        if (sphere == null || apercu.pivot() == null || vue.orientation.isDisabled()) return;
        double l = apercu.image().getWidth(), h = apercu.image().getHeight(), reduction = Math.min(1, 900 / Math.max(l, h));
        Cadrage nouveau = apercu.pivot().glisser(cadrage, a, b, geste, l / h);
        int lr = Math.max(1, (int) (l * reduction)), hr = Math.max(1, (int) (h * reduction));
        vue.apercu.simuler(couleurs.appliquer(apercu.pivot().dessiner(Rotation.produit(nouveau.rotation(), Rotation.transposee(sphere.cadrage().rotation())), lr, hr)), lr, hr);
        if (fini) cadrer(nouveau);
    }

    /** Un seul outil à la fois agit sur l'aperçu ; {@code garde} : celui qui vient d'être choisi, ou null. */
    private void reposerOutils(ToggleButton garde) {
        for (ToggleButton b : List.of(vue.centrer, vue.tourner, vue.suivre)) if (b != garde) b.setSelected(false);
        murs.clear();
        entourer(false);
    }

    private void montrerOutils(boolean orientable) {
        vue.orientation.setVisible(orientable && !vue.apercu.entourant.get());
        vue.recouvrement.setVisible(orientable && vue.apercu.entourant.get());
    }

    // ---- Défauts recouverts ----

    private void entourer(boolean oui) {
        vue.apercu.entourant.set(oui);
        if (vue.orientation.isVisible() || vue.recouvrement.isVisible()) montrerOutils(true);
        montrerTampon();
    }

    private void recouvrir(List<double[]> tour) {
        if (sphere == null || apercu.pivot() == null || exportEnCours) return;
        Tampon t = Tampon.entourer(tour.stream().map(p -> apercu.pivot().vise(sphere.cadrage(), p)).toList());
        if (t == null) {
            annoncer(t("Cette zone est trop grande : entourez le défaut de plus près, ou recouvrez-le en plusieurs fois."), true);
            return;
        }
        tampons.add(t);
        reglagesModifies();
    }

    /** Remplace la dernière retouche, ou la retire si {@code nouveau} est null. */
    private void changerTampon(Tampon nouveau) {
        tampons.removeLast();
        if (nouveau != null) tampons.add(nouveau);
        reglagesModifies();
        montrerTampon();
    }

    private void deformer() {
        if (formeRelue || tampons.isEmpty() || sphere == null || tampons.getLast().forme().equals(vue.forme())) return;
        tampons.add(tampons.removeLast().ajuster(vue.forme(), sphere.cadrage()));
        montrerTampon();
        actualiserBoutons();
        attenteForme.play();
    }

    private void montrerTampon() {
        if (!vue.deformationEnCours()) {
            formeRelue = true;
            vue.regler(tampons.isEmpty() ? Tampon.Forme.NEUTRE : tampons.getLast().forme());
            formeRelue = false;
        }
        if (!vue.apercu.entourant.get() || tampons.isEmpty() || sphere == null || apercu.pivot() == null) {
            vue.apercu.montrerZones(List.of(), List.of());
            return;
        }
        Tampon t = tampons.getLast();
        vue.apercu.montrerZones(placer(t.contour()), t.origine() == null ? List.of() : placer(t.origine()));
    }

    private List<double[]> placer(double[][] directions) {
        List<double[]> points = new ArrayList<>();
        for (double[] d : directions) points.add(apercu.pivot().place(sphere.cadrage(), d));
        return points;
    }

    // ---- Murs suivis à la souris ----

    private void suivreMur(double[] a, double[] b) {
        if (sphere == null || apercu.pivot() == null || vue.orientation.isDisabled() || !reglageAJour()) return;
        double[] mur = apercu.pivot().mur(sphere.cadrage(), a, b);
        if (mur == null) {
            annoncer(t("Tracez une ligne assez longue, du haut en bas d'un mur. Si l'image est couchée, tournez-la d'abord "
                + "de 90° avec les flèches."), true);
            return;
        }
        murs.add(mur);
        cadrer(cadrage.aplomb(murs));
        vue.apercu.montrerEntiere();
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

    // ---- Couleurs ----

    private void ouvrirCouleurs() {
        if (fenetreCouleurs == null) {
            fenetreCouleurs = new FenetreCouleurs(vue.getScene().getWindow(), () -> {
                couleurs = fenetreCouleurs.lire();
                if (vue.apercu.getImage() != null) montrerApercu(!fenetreCouleurs.enMouvement());
                actualiserBoutons();
            });
            fenetreCouleurs.regler(couleurs);
        }
        fenetreCouleurs.show();
        fenetreCouleurs.toFront();
    }

    private void choisirCouleurs(Couleurs c) {
        couleurs = c;
        if (fenetreCouleurs != null) fenetreCouleurs.regler(c);
    }

    /** Les couleurs sont posées sur l'image affichée, sans refaire l'assemblage. */
    private void montrerApercu(boolean detaille) {
        vue.apercu.montrer(couleurs.appliquer(apercu.image()), detaille ? couleurs.appliquer(apercu.fine()) : null);
    }

    // ---- Dosage des expositions ----

    /** Faux tant que l'aperçu ne correspond pas aux curseurs, à l'orientation et à la projection. */
    private boolean reglageAJour() {
        return sphere == null || sphere.cadrage() == cadrage && sphere.tampons().equals(tampons) && (sphere.simple() || Retouche.memeImage(sphere.retouche(), retouche)) && sphere.base().masques().equals(Assemblage.masques(masques, sphere.photos())) && sphere.projection().equals(regler(projection()))
                && (sphere.base().piles().isEmpty() || sphere.base().tons().equals(vue.tons()));
    }

    private void reglagesModifies() {
        actualiserBoutons();
        attenteReglages.playFromStart();
    }

    private Assemblage.Demande demande() {
        return new Assemblage.Demande(projet(), List.copyOf(photos), vue.carteGraphique.isSelected());
    }

    /** Refait la fusion et le rendu, sans recaler les photos. */
    private void appliquerReglages() {
        if (reglageAJour() || exportEnCours || vue.clairs.isValueChanging() || vue.moyens.isValueChanging()
                || vue.fonces.isValueChanging() || vue.reglage.isValueChanging()) return;
        if (apercuEnCours != null) apercuEnCours.cancel(false);
        Sphere actuelle = sphere;
        Assemblage.Demande demande = demande();
        Task<Apercu> tache = new Calcul<>() {
            @Override
            protected Apercu call() throws Exception {
                return assemblage.refaire(actuelle, demande, suivi());
            }
        };
        tache.setOnSucceeded(e -> afficher(actuelle.photos(), tache.getValue()));
        tache.setOnFailed(e -> echec(tache.getException()));
        apercuEnCours = tache;
        lancer(tache);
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
                    : t("{0} photos, de {1} à {2}", g.size(), g.getFirst().nom(), g.getLast().nom());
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

    // ---- Grille ----

    private void ouvrirGrille() {
        Grille reconnue = sphere == null ? null : sphere.calage().alignement().grille();
        fenetreGrille = new FenetreGrille(vue.getScene().getWindow(), photos.size(), grille != null ? grille : reconnue, grille != null, choix -> {
            if (java.util.Objects.equals(choix, grille)) return;
            grille = choix;
            actualiserApercu();
        });
        fenetreGrille.show();
    }

    /** Vrai si l'aperçu est une photo 360°, à enregistrer avec ses métadonnées. */
    private boolean photo360() {
        return sphere != null && !sphere.simple();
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

    // ---- Masques ----

    private void ouvrirMasques() {
        if (fenetreMasques == null)
            fenetreMasques = new FenetreMasques(vue.getScene().getWindow(), images, masques, () -> {
                if (sphere == null) rendreOrientable();
                else reglagesModifies();
            });
        fenetreMasques.actualiser(utiles());
        fenetreMasques.show();
        fenetreMasques.toFront();
    }

    // ---- Points de contrôle ----

    private void ouvrirPoints() {
        if (fenetrePoints == null)
            fenetrePoints = new FenetrePoints(vue.getScene().getWindow(), images, points, pointsEcartes, positions, liaison, () -> cadrage.rotation(), () -> {
                fenetrePoints.afficherMessage(t("Calcul en cours…"), false);
                fenetrePoints.appliquer.setDisable(true);
                actualiserApercu();
            });
        Set<String> placees = sphere == null ? Set.of() : sphere.calage().utilisees().stream()
                .map(i -> sphere.photos().get(i).id()).collect(Collectors.toSet());
        fenetrePoints.actualiser(utiles(), placees, ecarts(), photo360());
        fenetrePoints.show();
        fenetrePoints.toFront();
        if (sphere == null && vue.apercu.getImage() != null) {      // le Stitcher d'OpenCV ne dit rien de ses points
            fenetrePoints.afficherMessage(t("Recherche des points en cours…"), false);
            rendreOrientable();
        }
    }

    private void actualiserPoints(Set<String> placees) {
        List<Photo> utiles = utiles();
        if (fenetrePoints == null || utiles.size() < 2) return;
        fenetrePoints.appliquer.setDisable(false);
        fenetrePoints.actualiser(utiles, placees, ecarts(), photo360());
        List<String> restantes = utiles.stream().filter(p -> !placees.contains(p.id()))
                .map(p -> p.nom()).toList();
        fenetrePoints.afficherResultat(placees.isEmpty() ? t("Le calcul a échoué : voir le message de la fenêtre principale.")
                : restantes.isEmpty() ? t("Toutes les photos sont placées.")
                : t("Encore {0} à placer : {1}.", restantes.size(), String.join(", ", restantes)), !restantes.isEmpty());
    }

    private final FenetrePoints.Liaison liaison = new FenetrePoints.Liaison() {
        @Override
        public List<FenetrePoints.Automatique> automatiques() {
            return communs();
        }

        @Override
        public Report.Lien calage(Photo a, Photo b) {
            if (sphere == null) return null;
            int i = sphere.photos().indexOf(a), j = sphere.photos().indexOf(b);
            return i < 0 || j < 0 ? null : Report.parCalage(sphere.base().alignement(), i, j, a.reduite(), b.reduite());
        }
    };

    /** Points trouvés par le programme dans le dernier calcul, sauf ceux supprimés depuis. */
    private List<FenetrePoints.Automatique> communs() {
        if (sphere == null) return List.of();
        List<String> ids = sphere.photos().stream().map(Photo::id).toList();
        Map<Set<String>, List<PointControle>> ecartes = pointsEcartes.stream()
                .collect(Collectors.groupingBy(p -> Set.of(p.photoA(), p.photoB())));
        return sphere.base().alignement().communs().stream().map(c -> new FenetrePoints.Automatique(new PointControle(
                        ids.get(c.i()), c.couple()[0], c.couple()[1], ids.get(c.j()), c.couple()[2], c.couple()[3]), c.ecart()))
                .filter(p -> ecartes.getOrDefault(Set.of(p.point().photoA(), p.point().photoB()), List.of()).stream()
                        .noneMatch(p.point()::memeDetail)).toList();
    }

    /** Écart de chaque point manuel d'après le dernier calcul. */
    private Map<PointControle, Double> ecarts() {
        Map<PointControle, Double> ecarts = new HashMap<>();
        if (sphere != null)
            for (int i = 0; i < sphere.points().size(); i++) {
                double e = sphere.calage().alignement().ecarts()[i];
                if (!Double.isNaN(e)) ecarts.put(sphere.points().get(i), e);
            }
        return ecarts;
    }

    // ---- Visionneuse ----

    /** Refait le panorama à partir des photos réduites, plus finement que l'aperçu et sans attendre l'export. */
    private void visualiserResultat() {
        Sphere calee = sphere;
        Assemblage.Demande demande = demande();
        visualiser(t("Visualisation du résultat"), new Task<>() {
            @Override
            protected FenetreVisionneuse.Contenu call() throws Exception {
                try (Assemblage.Vue interieur = assemblage.interieur(calee, demande, LARGEUR_VISIONNEUSE)) {
                    return contenu(interieur.image(), interieur.champ());
                }
            }
        });
    }

    private void choisirPanorama() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(t("Choisissez un panorama"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Images"), "*.jpg", "*.jpeg", "*.png", "*.tif", "*.tiff", "*.webp"));
        File choix = dialogue.showOpenDialog(vue.getScene().getWindow());
        if (choix != null) visualiser(choix.toPath());
    }

    /** Montre un panorama enregistré dans la visionneuse. */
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
                t("Ce fichier n'indique pas son champ visuel : les formes peuvent paraître déformées."));
    }

    // ---- Export ----

    /** Demande le format, la taille et les limites de l'image, puis le nom du fichier. */
    private void preparerEnregistrement() {
        Image image = apercu.image();                        // sans les couleurs : les changer ne touche pas aux limites
        Enregistrement d = dernierChoix;
        if (image != imageDecoupee)                          // les anciennes limites couperaient une autre image au hasard
            d = d.avec(Enregistrement.Limites.ENTIERES);
        boolean fine = sphere != null && utiles().stream().anyMatch(Photo::fine);
        fenetreEnregistrement = new FenetreEnregistrement(vue.getScene().getWindow(), vue.apercu.getImage(), taillePleine, apercu.detail(), fine,
                photo360() && sphere.projection().directe(), d, choix -> {
            dernierChoix = choix;
            imageDecoupee = image;
            choisirDestination(choix);
        });
        fenetreEnregistrement.show();
    }

    private void choisirDestination(Enregistrement choix) {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(t("Enregistrer le panorama"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName((!photo360() ? "panorama." : sphere.projection().planete() ? t("planete") + "." : "sphere.")
                + choix.format().extensions.getFirst());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t(choix.format().nom),
                choix.format().extensions.stream().map(x -> "*." + x).toList()));
        File fichier = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (fichier == null) return;

        Path voulue = fichier.toPath(), destination = avecExtension(voulue, choix.format());
        // Windows n'a demandé confirmation que pour le nom saisi.
        if (!destination.equals(voulue) && Files.exists(destination)) {
            vue.afficherStatut(t("Le fichier {0} existe déjà : choisissez un autre nom.", destination.getFileName()), true);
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

    /** Enregistre avec les réglages de départ du format. */
    void exporter(Path destination) {
        exporter(destination, Enregistrement.parDefaut(Enregistrement.Format.de(destination)));
    }

    /** Enregistre le panorama en pleine résolution, sans jamais remplacer une photo d'origine. */
    void exporter(Path destination, Enregistrement choix) {
        if (photos.stream().anyMatch(p -> p.fichier().toAbsolutePath().equals(destination.toAbsolutePath()))) {
            vue.afficherStatut(t("Ce fichier est une de vos photos d'origine : choisissez un autre nom."), true);
            return;
        }
        Assemblage.Demande demande = demande();
        Apercu affiche = apercu;
        ecrire(suivi -> assemblage.enregistrer(affiche, demande, choix, destination, suivi));
    }

    /** Long travail qui aboutit à un fichier et à un message. */
    @FunctionalInterface
    private interface Ecriture {
        String faire(Suivi suivi) throws Exception;
    }

    /** Verrouille la fenêtre le temps d'écrire un fichier, puis affiche le message obtenu. */
    private void ecrire(Ecriture travail) {
        Task<String> tache = new Calcul<>() {
            @Override
            protected String call() throws Exception {
                return travail.faire(suivi());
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
        tache.setOnCancelled(e -> {
            exportEnCours = false;
            detacherProgression();
            vue.afficherStatut(t("Enregistrement arrêté."), false);
            actualiserBoutons();
        });
        vue.arreter.setOnAction(e -> tache.cancel(false));
        vue.arreter.setVisible(true);
        avertissementImport = "";
        exportEnCours = true;
        actualiserBoutons();
        lancer(tache);
    }

    private void publier() {
        Path page = choisirPage(t("Publier en page web"));
        if (page != null) publier(page);
    }

    private void publierDetails() {
        Path page = choisirPage(t("Publier avec tous les détails"));
        if (page != null) publierDetails(page);
    }

    /** Null si l'utilisateur renonce. */
    private Path choisirPage(String titre) {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(titre);
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName((nomProjet.get().isEmpty() ? "panorama" : nomProjet.get()) + ".html");
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Page web"), "*.html"));
        File fichier = dialogue.showSaveDialog(vue.getScene().getWindow());
        return fichier == null ? null : ImageService.extension(fichier.toPath()).equals("html") ? fichier.toPath() : Path.of(fichier + ".html");
    }

    /** Crée la page web du panorama affiché. */
    void publier(Path page) {
        Assemblage.Demande demande = demande();
        Apercu affiche = apercu;
        ecrire(suivi -> assemblage.publier(affiche, demande, page, suivi));
    }

    /** Crée la page web qui permet de zoomer jusqu'au moindre détail. */
    void publierDetails(Path page) {
        Assemblage.Demande demande = demande();
        Apercu affiche = apercu;
        ecrire(suivi -> assemblage.publierDetails(affiche, demande, page, suivi));
    }

    // ---- Faces de cube ----

    private void exporterCube() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(t("Nom commun aux six faces"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName((nomProjet.get().isEmpty() ? "cube" : nomProjet.get()) + ".jpg");
        for (Enregistrement.Format f : Enregistrement.Format.values())
            dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t(f.nom), f.extensions.stream().map(x -> "*." + x).toList()));
        File fichier = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (fichier != null) exporterCube(avecExtension(fichier.toPath(), Enregistrement.Format.values()[
                Math.max(0, dialogue.getExtensionFilters().indexOf(dialogue.getSelectedExtensionFilter()))]));
    }

    /** Enregistre les six faces de cube, si aucune n'existe déjà. */
    void exporterCube(Path nom) {
        for (Assemblage.Face f : Assemblage.Face.values())            // Windows n'a rien pu demander : ces noms ne sont pas celui saisi
            if (Files.exists(f.fichier(nom))) {
                vue.afficherStatut(t("Le fichier {0} existe déjà : choisissez un autre nom.", f.fichier(nom).getFileName()), true);
                return;
            }
        Sphere calee = sphere;
        boolean carte = vue.carteGraphique.isSelected();
        Enregistrement d = dernierChoix, choix = new Enregistrement(Enregistrement.Format.de(nom), d.qualite(), d.compression(), true,
                Enregistrement.Taille.REELLE, 0, Enregistrement.Limites.ENTIERES, d.informations());
        Couleurs teintes = couleurs;
        ecrire(suivi -> assemblage.exporterCube(calee, teintes, carte, choix, nom, suivi));
    }

    // ---- Retouche du sol ----

    private void extraireSol() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(t("Enregistrer l'image du nadir"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.setInitialFileName("nadir.png");
        dialogue.getExtensionFilters().addAll(new FileChooser.ExtensionFilter(t("Image PNG"), "*.png"), new FileChooser.ExtensionFilter(t("Image TIFF"), "*.tif"));
        File fichier = dialogue.showSaveDialog(vue.getScene().getWindow());
        if (fichier != null) extraireSol(fichier.toPath());
    }

    /** Enregistre le sol vu d'en haut, pour le retoucher dans un autre logiciel. */
    void extraireSol(Path destination) {
        // Une retouche déjà posée garde sa place : on la reprend là où elle est.
        if (retouche == null || !retouche.posee()) retouche = Retouche.sous(sphere.cadrage());
        Sphere calee = sphere;
        Retouche place = retouche;
        boolean carte = vue.carteGraphique.isSelected();
        ecrire(suivi -> assemblage.extraireSol(calee, place, carte, destination, suivi));
    }

    private void remettreSol() {
        FileChooser dialogue = new FileChooser();
        dialogue.setTitle(t("Choisissez l'image du nadir retouchée"));
        dialogue.setInitialDirectory(dossierInitial());
        dialogue.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Images"), "*.png", "*.tif", "*.tiff", "*.jpg", "*.jpeg"));
        File fichier = dialogue.showOpenDialog(vue.getScene().getWindow());
        if (fichier != null) remettreSol(fichier.toPath());
    }

    /** Remet dans le panorama l'image du sol retouchée. */
    void remettreSol(Path fichier) {
        Retouche place = retouche != null ? retouche : Retouche.sous(sphere.cadrage());
        Task<Retouche> tache = new Task<>() {
            @Override
            protected Retouche call() throws Exception {
                updateMessage(t("Lecture de {0}…", fichier.getFileName()));
                return assemblage.remettreSol(place, fichier.toAbsolutePath());
            }
        };
        tache.setOnSucceeded(e -> {
            importsEnCours--;
            retouche = tache.getValue();
            reglagesModifies();
        });
        tache.setOnFailed(e -> {
            importsEnCours--;
            echec(tache.getException());
        });
        importsEnCours++;
        lancer(tache);
    }

    // ---- Traitement par lots ----

    private void ouvrirLots() {
        if (fenetreLots == null) fenetreLots = new FenetreLots(vue.getScene().getWindow(), this::traiterLots, () -> arretLots = true);
        fenetreLots.show();
        fenetreLots.toFront();
    }

    private void traiterLots(List<FenetreLots.Travail> travaux) {
        if (exportEnCours || importsEnCours > 0) {
            fenetreLots.message.setText(t("Attendez la fin de l'enregistrement en cours."));
            return;
        }
        if (travaux.isEmpty()) return;
        FenetreLots fenetre = fenetreLots;
        Enregistrement.Format format = fenetre.format.getValue();
        Projet modele = fenetre.modele();
        boolean masques = fenetre.masques.isSelected();
        boolean carte = vue.carteGraphique.isSelected();
        arretLots = false;
        fenetre.occuper(true);
        Task<String> tache = new Task<>() {
            @Override
            protected String call() {
                int faits = 0;
                for (FenetreLots.Travail t : travaux) {
                    if (arretLots) break;
                    updateMessage(t("Traitement par lots : {0} ({1} sur {2})…", t.source.getFileName(), ++faits, travaux.size()));
                    updateProgress(faits - 1, travaux.size());
                    long[] dernier = {0};
                    Suivi suivi = (texte, fraction) -> {
                        if (arretLots) throw new CancellationException();
                        if (System.nanoTime() - dernier[0] < 100_000_000) return;      // ne pas noyer la fenêtre
                        dernier[0] = System.nanoTime();
                        Platform.runLater(() -> fenetre.changer(t, FenetreLots.Etat.EN_COURS, texte));
                    };
                    try {
                        String message = assemblage.traiter(t.source, format, modele, masques, carte, suivi);
                        Platform.runLater(() -> fenetre.changer(t, FenetreLots.Etat.FAIT, message));
                    } catch (CancellationException e) {
                        Platform.runLater(() -> fenetre.changer(t, FenetreLots.Etat.ATTENTE, t("Arrêté, à refaire")));
                    } catch (Exception | OutOfMemoryError e) {              // un échec n'arrête pas les suivants
                        e.printStackTrace();
                        Platform.runLater(() -> fenetre.changer(t, FenetreLots.Etat.ECHEC, Assemblage.expliquer(e)));
                    }
                }
                return arretLots ? t("Traitement par lots arrêté.") : t("Traitement par lots terminé.");
            }
        };
        tache.setOnSucceeded(e -> finirLots(fenetre, tache.getValue(), false));
        tache.setOnFailed(e -> finirLots(fenetre, Assemblage.expliquer(tache.getException()), true));
        exportEnCours = true;
        lancer(tache);
    }

    private void finirLots(FenetreLots fenetre, String message, boolean erreur) {
        exportEnCours = false;
        detacherProgression();
        fenetre.occuper(false);
        vue.afficherStatut(message, erreur);
        actualiserBoutons();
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
        vue.arreter.setVisible(false);
    }

    private void echec(Throwable erreur) {
        detacherProgression();
        erreur.printStackTrace();
        vue.afficherStatut(Assemblage.expliquer(erreur) + avertissementImport, true);
        actualiserBoutons();
    }

    private void actualiserBoutons() {
        attenteHistorique.play();                              // sans repartir : des mises à jour répétées repousseraient l'étape
        actualiserHistorique();
        vue.parcourir.setDisable(exportEnCours);
        vue.type.setDisable(exportEnCours);
        vue.ouvrirProjet.setDisable(exportEnCours || importsEnCours > 0);
        vue.enregistrerProjet.setDisable(exportEnCours || importsEnCours > 0 || photos.isEmpty());
        vue.enregistrerProjetSous.setDisable(vue.enregistrerProjet.isDisable());
        vue.reprendreReglages.setDisable(vue.enregistrerProjet.isDisable());
        vue.reglageProjection.setDisable(exportEnCours || vue.apercu.getImage() == null);
        vue.projection.setDisable(exportEnCours || vue.apercu.getImage() == null);
        vue.points.setDisable(exportEnCours || utiles().size() < 2 || vue.enPlat.get());
        if (fenetrePoints != null && (exportEnCours || vue.enPlat.get())) fenetrePoints.close();
        vue.masques.setDisable(exportEnCours || utiles().size() < 2 || vue.enPlat.get());
        if (fenetreMasques != null && (exportEnCours || vue.enPlat.get())) fenetreMasques.close();
        vue.couleurs.setDisable(exportEnCours || vue.apercu.getImage() == null);
        if (fenetreCouleurs != null) fenetreCouleurs.getScene().getRoot().setDisable(vue.couleurs.isDisable());
        vue.defaut.setDisable(vue.couleurs.isDisable() || vue.enPlat.get());
        vue.recouvrement.setDisable(vue.couleurs.isDisable());
        vue.ailleurs.setDisable(tampons.isEmpty());
        vue.oterDefaut.setDisable(tampons.isEmpty());
        vue.deformation.setDisable(tampons.isEmpty() || tampons.getLast().deplacement() == null);
        vue.vider.setDisable(exportEnCours || photos.isEmpty());
        vue.grille.setDisable(exportEnCours || importsEnCours > 0 || utiles().size() < 3);
        vue.objectifs.setDisable(exportEnCours || photos.stream().noneMatch(p -> p.partie() == Photo.Partie.ENTIERE));
        if (fenetreObjectifs != null && (exportEnCours || photos.isEmpty())) fenetreObjectifs.hide();
        vue.recadrer.setDisable(exportEnCours);
        vue.getTop().setDisable(exportEnCours);
        vue.enregistrer.setDisable(exportEnCours || importsEnCours > 0 || vue.apercu.getImage() == null
                || !reglageAJour());
        vue.voir.setDisable(vue.enregistrer.isDisable() || vue.enPlat.get());
        vue.publier.setDisable(vue.voir.isDisable());
        vue.publierDetails.setDisable(vue.voir.isDisable());
        vue.cube.setDisable(vue.enregistrer.isDisable() || !photo360());
        vue.extraireSol.setDisable(vue.enregistrer.isDisable() || !photo360());
        vue.remettreSol.setDisable(vue.enregistrer.isDisable() || !photo360());
        vue.retirerSol.setDisable(exportEnCours || !photo360() || retouche == null || !retouche.posee());
        vue.melangeur.setDisable(exportEnCours);
        vue.orientation.setDisable(exportEnCours || vue.apercu.getImage() == null);
        vue.orientationNeutre.setDisable(cadrage == Cadrage.NEUTRE && !orientable);
    }

    private File dossierInitial() {
        return dernierDossier != null && dernierDossier.isDirectory() ? dernierDossier : null;
    }
}
