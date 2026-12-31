package pano;

import static pano.Langue.t;

import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Assemble plusieurs panoramas à la suite. */
class FenetreLots extends Stage {

    /** Avancement d'un panorama. */
    enum Etat { ATTENTE, EN_COURS, FAIT, ECHEC }

    /** Un panorama à faire. Ne change que sur le thread de JavaFX. */
    static class Travail {
        /** Dossier de photos ou projet. */
        final Path source;
        /** Seconde ligne de la liste : avancement, résultat ou raison de l'échec. */
        final StringProperty detail = new SimpleStringProperty(t("En attente"));
        Etat etat = Etat.ATTENTE;

        Travail(Path source) {
            this.source = source;
        }
    }

    final ObservableList<Travail> travaux = FXCollections.observableArrayList();
    private final ReadOnlyBooleanWrapper occupee = new ReadOnlyBooleanWrapper();
    private final ListView<Travail> liste = new ListView<>(travaux);
    final Button lancer = new Button(t("Lancer")), arreter = new Button(t("Arrêter"));
    private final Button dossier = new Button(t("Ajouter un dossier…")), projets = new Button(t("Ajouter des projets…")), retirer = new Button(t("Retirer"));
    final ComboBox<Enregistrement.Format> format = new ComboBox<>();
    private final Button choisirModele = new Button(t("Reprendre ceux d'un projet…")), automatiques = new Button(t("Automatiques"));
    private final Label nomModele = new Label();
    final CheckBox masques = new CheckBox(t("avec ses masques"));
    private Projet modele;                                 // null : tout est automatique
    final Label message = new Label();
    private File dernier;

    /**
     * @param traiter reçoit les travaux en attente
     * @param arret   demande l'arrêt après l'étape en cours
     */
    FenetreLots(Window parent, Consumer<List<Travail>> traiter, Runnable arret) {
        initOwner(parent);
        setTitle(t("Traitement par lots"));
        Label aide = new Label(t("Chaque dossier de photos donne un panorama, reconnu et assemblé automatiquement. Un projet garde "
                + "ses propres réglages. Le résultat est enregistré à côté du dossier ou du projet, sans remplacer de "
                + "fichier."));
        aide.setWrapText(true);
        aide.setMinHeight(Region.USE_PREF_SIZE);
        liste.setPlaceholder(new Label(t("Ajoutez des dossiers ou des projets, ou déposez-les ici.")));
        liste.setAccessibleText(t("Panoramas à faire"));
        liste.setCellFactory(l -> new Ligne());
        VBox.setVgrow(liste, Priority.ALWAYS);

        dossier.setOnAction(e -> {
            DirectoryChooser choix = new DirectoryChooser();
            choix.setTitle(t("Choisissez un dossier de photos, ou un dossier qui en contient plusieurs"));
            if (dernier != null && dernier.isDirectory()) choix.setInitialDirectory(dernier);
            File f = choix.showDialog(this);
            if (f != null) ajouter(List.of(f.toPath()));
        });
        projets.setOnAction(e -> {
            FileChooser choix = new FileChooser();
            choix.setTitle(t("Choisissez des projets"));
            choix.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Projet PanoCreator"), "*." + Projet.EXTENSION));
            if (dernier != null && dernier.isDirectory()) choix.setInitialDirectory(dernier);
            List<File> f = choix.showOpenMultipleDialog(this);
            if (f != null) ajouter(f.stream().map(File::toPath).toList());
        });
        retirer.setOnAction(e -> travaux.remove(liste.getSelectionModel().getSelectedItem()));
        retirer.disableProperty().bind(occupee.or(liste.getSelectionModel().selectedItemProperty().isNull()));
        dossier.disableProperty().bind(occupee);
        projets.disableProperty().bind(occupee);
        format.getItems().setAll(Enregistrement.Format.values());
        format.setValue(Enregistrement.Format.JPEG);
        format.disableProperty().bind(occupee);
        Label nomFormat = new Label(t("Type de fichier des dossiers :"));
        nomFormat.setLabelFor(format);
        Region ressort = new Region();
        HBox.setHgrow(ressort, Priority.ALWAYS);
        HBox haut = new HBox(8, dossier, projets, retirer, ressort, nomFormat, format);
        haut.setAlignment(Pos.CENTER_LEFT);

        choisirModele.setOnAction(e -> {
            FileChooser choix = new FileChooser();
            choix.setTitle(t("Reprendre les réglages d'un projet"));
            choix.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("Projet PanoCreator"), "*." + Projet.EXTENSION));
            if (dernier != null && dernier.isDirectory()) choix.setInitialDirectory(dernier);
            File f = choix.showOpenDialog(this);
            if (f != null) reprendre(f.toPath());
        });
        automatiques.setOnAction(e -> reprendre(null));
        masques.setTooltip(new Tooltip(t("Utile si le trépied se trouve toujours au même endroit des photos.")));
        for (Region r : new Region[]{choisirModele, automatiques, masques}) {
            r.disableProperty().bind(occupee);
            r.setMinWidth(Region.USE_PREF_SIZE);
        }
        for (Region r : new Region[]{automatiques, masques}) r.managedProperty().bind(r.visibleProperty());
        nomModele.setMinWidth(0);
        HBox reglages = new HBox(8, nomModele, masques, choisirModele, automatiques);
        reglages.setAlignment(Pos.CENTER_LEFT);
        reprendre(null);

        lancer.getStyleClass().add("principal");
        lancer.setOnAction(e -> {
            // Relancer reprend aussi les échecs : la cause a pu être corrigée.
            for (Travail t : travaux) if (t.etat != Etat.FAIT) changer(t, Etat.ATTENTE, t("En attente"));
            traiter.accept(travaux.stream().filter(t -> t.etat == Etat.ATTENTE).toList());
        });
        lancer.disableProperty().bind(occupee.or(javafx.beans.binding.Bindings.isEmpty(travaux)));
        arreter.disableProperty().bind(occupee.not());
        arreter.setOnAction(e -> {
            message.setText(t("Arrêt dès que possible…"));
            arret.run();
        });
        message.setWrapText(true);
        message.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(message, Priority.ALWAYS);
        HBox bas = new HBox(10, message, arreter, lancer);
        bas.setAlignment(Pos.CENTER_LEFT);
        for (Region r : new Region[]{dossier, projets, retirer, nomFormat, lancer, arreter}) r.setMinWidth(Region.USE_PREF_SIZE);

        VBox racine = new VBox(12, aide, haut, reglages, liste, bas);
        racine.getStyleClass().add("fenetre");
        racine.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles() && !occupee.get()) e.acceptTransferModes(TransferMode.COPY);
            e.consume();
        });
        racine.setOnDragDropped(e -> {
            e.setDropCompleted(true);
            ajouter(e.getDragboard().getFiles().stream().map(File::toPath).toList());
            e.consume();
        });
        Scene scene = new Scene(racine, 1000, 560);
        scene.getStylesheets().add(PanoApp.class.getResource("style.css").toExternalForm());
        setScene(scene);
        setMinWidth(960);
        setMinHeight(400);
    }

    /** Ajoute les dossiers et les projets trouvés, sans doublon. */
    void ajouter(List<Path> sources) {
        int avant = travaux.size();
        for (Path s : sources) {
            dernier = s.toAbsolutePath().getParent() == null ? null : s.toAbsolutePath().getParent().toFile();
            try {
                for (Path p : Lots.trouver(s))
                    if (travaux.stream().noneMatch(t -> t.source.equals(p))) travaux.add(new Travail(p));
            } catch (IOException e) {
                message.setText(t("Ce dossier ne peut pas être lu : {0}", s));
                return;
            }
        }
        message.setText(travaux.size() > avant ? "" : t("Rien de nouveau à ajouter : il faut au moins deux photos dans un dossier."));
    }

    /** Projet dont les dossiers reprennent les réglages ; null pour revenir à l'automatique. */
    void reprendre(Path projet) {
        try {
            modele = projet == null ? null : Projet.lire(projet);
        } catch (IOException e) {
            message.setText(e instanceof java.nio.file.FileSystemException ? Assemblage.expliquer(e) : e.getMessage());
            return;
        }
        message.setText("");
        nomModele.setText(modele == null ? t("Réglages des dossiers : automatiques")
                : t("Réglages des dossiers : ceux de « {0} »", projet.getFileName()));
        automatiques.setVisible(modele != null);
        masques.setVisible(modele != null && !modele.masques().isEmpty());
        masques.setSelected(false);
        if (modele != null) format.setValue(modele.enregistrement().format());
    }

    /** Projet dont les dossiers reprennent les réglages ; null s'ils sont automatiques. */
    Projet modele() {
        return modele;
    }

    /** Vrai pendant le traitement. */
    ReadOnlyBooleanProperty occupeeProperty() {
        return occupee.getReadOnlyProperty();
    }

    /** Passe la fenêtre en traitement, ou affiche le bilan à la fin. */
    void occuper(boolean oui) {
        occupee.set(oui);
        if (oui) {
            message.setText(t("Vous pouvez laisser l'ordinateur travailler."));
            return;
        }
        long faits = travaux.stream().filter(t -> t.etat == Etat.FAIT).count(), echecs = travaux.stream().filter(t -> t.etat == Etat.ECHEC).count();
        message.setText(t("Terminé : {0} réussi(s), {1} échec(s){2}", faits, echecs, (faits + echecs < travaux.size() ? t(", {0} non traité(s).", (travaux.size() - faits - echecs)) : ".")));
    }

    /** Met à jour une ligne de la liste. */
    void changer(Travail t, Etat etat, String detail) {
        t.etat = etat;
        t.detail.set(detail);
        liste.refresh();
    }

    private static class Ligne extends ListCell<Travail> {
        private final Label nom = new Label(), detail = new Label();
        private final VBox contenu = new VBox(2, nom, detail);

        Ligne() {
            nom.setStyle("-fx-font-weight: bold;");
            detail.setWrapText(true);
            contenu.prefWidthProperty().bind(widthProperty().subtract(30));
            setPrefWidth(0);
        }

        @Override
        protected void updateItem(Travail t, boolean vide) {
            super.updateItem(t, vide);
            detail.textProperty().unbind();
            setGraphic(vide || t == null ? null : contenu);
            if (vide || t == null) return;
            nom.setText((t.etat == Etat.FAIT ? "✓ " : t.etat == Etat.ECHEC ? "✕ " : t.etat == Etat.EN_COURS ? "▶ " : "") + t.source);
            detail.textProperty().bind(t.detail);
            detail.getStyleClass().remove("erreur");
            if (t.etat == Etat.ECHEC) detail.getStyleClass().add("erreur");
        }
    }
}
