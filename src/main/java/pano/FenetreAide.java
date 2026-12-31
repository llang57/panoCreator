package pano;

import static pano.Langue.t;

import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.input.DragEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.web.WebView;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.w3c.dom.events.EventTarget;

import java.util.function.Consumer;

/** Mode d'emploi, lu dans le programme : la page est docs/aide.html, embarquée à la construction. */
class FenetreAide extends Stage {

    final WebView page = new WebView();

    /** @param navigateur ouvre une adresse Internet hors du programme */
    FenetreAide(Window parent, Consumer<String> navigateur) {
        initOwner(parent);
        setTitle(t("Aide de PanoCreator"));
        page.setContextMenuEnabled(false);
        // Une photo lâchée ici remplacerait l'aide.
        page.addEventFilter(DragEvent.ANY, DragEvent::consume);
        page.getEngine().getLoadWorker().stateProperty().addListener((o, avant, etat) -> {
            if (etat != Worker.State.SUCCEEDED) return;
            detournerLiens(page.getEngine().getDocument(), navigateur);
            colorer();
        });
        Theme.sombre().addListener((o, avant, apres) -> colorer());
        page.getEngine().load(FenetreAide.class.getResource(Langue.anglais() ? "aide/aide-en.html" : "aide/aide.html").toExternalForm());

        Scene scene = new Scene(page, 1080, 760);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.ESCAPE), this::hide);
        setMinWidth(480);
        setMinHeight(360);
        setScene(scene);
    }

    private void colorer() {
        if (page.getEngine().getDocument() != null)
            page.getEngine().getDocument().getDocumentElement().setAttribute("data-theme", Theme.sombre().get() ? "sombre" : "clair");
    }

    /** Montre la fenêtre, même réduite ou cachée derrière une autre. */
    void ouvrir() {
        setIconified(false);
        show();
        toFront();
    }

    private static void detournerLiens(Document document, Consumer<String> navigateur) {
        NodeList liens = document.getElementsByTagName("a");
        for (int i = 0; i < liens.getLength(); i++) {
            String adresse = ((Element) liens.item(i)).getAttribute("href");
            if (!adresse.startsWith("http")) continue;
            ((EventTarget) liens.item(i)).addEventListener("click", e -> {
                e.preventDefault();
                navigateur.accept(adresse);
            }, false);
        }
    }
}
