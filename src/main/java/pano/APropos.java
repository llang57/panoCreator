package pano;

import static pano.Langue.t;

import javafx.scene.control.Alert;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Window;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;
import java.util.function.Consumer;

/** Boîte « À propos », aussi affichée au démarrage : version, page du projet et logiciels utilisés. */
final class APropos {

    /** Page du projet sur GitHub. */
    static final String PROJET = "https://github.com/llang57/panoCreator";

    private APropos() {
    }

    /** @param navigateur ouvre une adresse Internet hors du programme */
    static Alert creer(Window parent, Consumer<String> navigateur) {
        Label role = texte(t("Assemble vos photos en panorama ou en photo sphérique 360°.\nLogiciel libre et gratuit, sous "
                + "licence MIT. © 2026 Laurent LANG"));
        Hyperlink projet = new Hyperlink(t("Page du projet et nouvelles versions"));
        projet.setOnAction(e -> navigateur.accept(PROJET + "/releases"));
        Hyperlink probleme = new Hyperlink(t("Signaler un problème"));
        probleme.setOnAction(e -> navigateur.accept(PROJET + "/issues"));
        Label merci = texte(t("""
                PanoCreator utilise ces logiciels libres :
                • OpenCV et OpenBLAS : calage et assemblage
                • LibRaw : lecture des fichiers RAW
                • FFmpeg : lecture des photos HEIC
                • metadata-extractor : informations des photos
                • JavaCPP et JavaFX : fonctionnement et fenêtres"""));

        CheckBox demarrage = new CheckBox(t("Afficher au démarrage"));
        demarrage.setSelected(Parametres.aProposAuDemarrage());
        demarrage.setOnAction(e -> Parametres.aProposAuDemarrage(demarrage.isSelected()));

        VBox contenu = new VBox(12, role, new VBox(projet, probleme), merci, demarrage);
        contenu.setPrefWidth(440);
        Alert boite = new Alert(Alert.AlertType.INFORMATION);
        boite.initOwner(parent);
        boite.initModality(Modality.NONE);          // on peut déposer ses photos sans la fermer
        boite.setTitle(t("À propos de PanoCreator"));
        boite.setHeaderText(t("PanoCreator {0}", version()));
        boite.setGraphic(Icone.vue(64));
        boite.getDialogPane().setContent(contenu);
        boite.getDialogPane().setStyle("-fx-font-size: 14px;");
        return boite;
    }

    private static Label texte(String t) {
        Label l = new Label(t);
        l.setWrapText(true);
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);      // la boîte ne compte pas la ligne ajoutée par le retour automatique
        return l;
    }

    /** Numéro du pom.xml, inscrit dans version.properties par Maven. */
    static String version() {
        try (InputStream flux = APropos.class.getResourceAsStream("version.properties")) {
            Properties p = new Properties();
            p.load(flux);
            return p.getProperty("version");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
