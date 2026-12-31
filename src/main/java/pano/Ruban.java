package pano;

import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Labeled;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;
import javafx.scene.text.TextAlignment;

/**
 * Outils les plus utiles, à portée de clic sous le menu. Chaque bouton agit par la commande du menu, dont il suit l'état :
 * rien n'est à prévoir ici quand une commande change. Si la fenêtre est étroite, une flèche au bout donne accès au reste.
 */
class Ruban extends ToolBar {

    // Icônes Material Design (licence Apache 2.0), comme dans editeurPanovisu ; MUR, POINTS et SOL sont dessinées dans le même style.
    static final String PHOTOS = "M19 7v3h-2V7h-3V5h3V2h2v3h3v2zM16 11V8h-3V5H5c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2v-8zM5 19l3-4 2 3 3-4 4 5z";
    static final String OUVRIR = "M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm-1 12H5c-.55"
            + " 0-1-.45-1-1V9c0-.55.45-1 1-1h14c.55 0 1 .45 1 1v8c0 .55-.45 1-1 1z";
    static final String DISQUETTE = "M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm2 16H5V5h11.17L19 7.83V19zm-7-7c-1.66 0-3 1.34-3 3s1.34"
            + " 3 3 3 3-1.34 3-3-1.34-3-3-3zM6 6h9v4H6z";
    static final String ANNULER = "M12.5 8c-2.65 0-5.05.99-6.9 2.6L2 7v9h9l-3.62-3.62c1.39-1.16 3.16-1.88 5.12-1.88 3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08"
            + " 11.03 17.15 8 12.5 8z";
    static final String RETABLIR = "M18.4 10.6C16.55 8.99 14.15 8 11.5 8c-4.65 0-8.58 3.03-9.96 7.22L3.9 16c1.05-3.19 4.05-5.5 7.6-5.5 1.95 0 3.73.72 5.12"
            + " 1.88L13 16h9V7l-3.6 3.6z";
    static final String CENTRE = "M12 8c-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4-1.79-4-4-4zm8.94 3c-.46-4.17-3.77-7.48-7.94-7.94V1h-2v2.06C6.83 3.52 3.52"
            + " 6.83 3.06 11H1v2h2.06c.46 4.17 3.77 7.48 7.94 7.94V23h2v-2.06c4.17-.46 7.48-3.77 7.94-7.94H23v-2h-2.06zM12 19c-3.87"
            + " 0-7-3.13-7-7s3.13-7 7-7 7 3.13 7 7-3.13 7-7 7z";
    static final String TOURNER = "M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46C19.54 15.03 20 13.57 20 12c0-4.42-3.58-8-8-8zm0"
            + " 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74C4.46 8.97 4 10.43 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z";
    static final String MUR = "M4 3h2v18H4zM18 3h2v18h-2zM11 3h2v7h-2zM12 10l3.5 5-3.5 6-3.5-6z";
    static final String PALETTE = "M12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9c.83 0 1.5-.67 1.5-1.5 0-.39-.15-.74-.39-1.01-.23-.26-.38-.61-.38-.99 0-.83.67-1.5"
            + " 1.5-1.5H16c2.76 0 5-2.24 5-5 0-4.42-4.03-8-9-8zm-5.5 9c-.83 0-1.5-.67-1.5-1.5S5.67 9 6.5 9 8 9.67 8 10.5 7.33 12 6.5"
            + " 12zm3-4C8.67 8 8 7.33 8 6.5S8.67 5 9.5 5s1.5.67 1.5 1.5S10.33 8 9.5 8zm5 0c-.83 0-1.5-.67-1.5-1.5S13.67 5 14.5 5s1.5.67 1.5"
            + " 1.5S15.33 8 14.5 8zm3 4c-.83 0-1.5-.67-1.5-1.5S16.67 9 17.5 9s1.5.67 1.5 1.5-.67 1.5-1.5 1.5z";
    static final String PANSEMENT = "M17.73 12.02l3.98-3.98c.39-.39.39-1.02 0-1.41l-4.34-4.34c-.39-.39-1.02-.39-1.41 0l-3.98 3.98L8 2.29C7.8 2.1 7.55 2 7.29"
            + " 2c-.25 0-.51.1-.7.29L2.25 6.63c-.39.39-.39 1.02 0 1.41l3.98 3.98L2.25 16c-.39.39-.39 1.02 0 1.41l4.34 4.34c.39.39 1.02.39"
            + " 1.41 0l3.98-3.98 3.98 3.98c.2.2.45.29.71.29.26 0 .51-.1.71-.29l4.34-4.34c.39-.39.39-1.02 0-1.41l-3.99-3.98zM12 9c.55 0 1"
            + " .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1 1-1zm-4.71 1.96L3.66 7.34l3.63-3.63 3.62 3.62-3.62 3.63zM10 13c-.55 0-1-.45-1-1s.45-1"
            + " 1-1 1 .45 1 1-.45 1-1 1zm2 2c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1zm2-4c.55 0 1 .45 1 1s-.45 1-1 1-1-.45-1-1 .45-1"
            + " 1-1zm2.66 9.34l-3.63-3.62 3.63-3.63 3.62 3.62-3.62 3.63z";
    static final String PINCEAU = "M7 14c-1.66 0-3 1.34-3 3 0 1.31-1.16 2-2 2 .92 1.22 2.49 2 4 2 2.21 0 4-1.79 4-4"
            + " 0-1.66-1.34-3-3-3zm13.71-9.37l-1.34-1.34c-.39-.39-1.02-.39-1.41 0L9 12.25 11.75 15l8.96-8.96c.39-.39.39-1.02 0-1.41z";
    static final String POINTS = "M5 2h2v3h3v2H7v3H5V7H2V5h3zM17 14h2v3h3v2h-3v3h-2v-3h-3v-2h3zM9.5 8.1l6.4 6.4-1.4 1.4-6.4-6.4z";
    static final String APPAREIL = "M12 8.8a3.2 3.2 0 1 0 0 6.4a3.2 3.2 0 1 0 0-6.4zM9 2L7.17 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9"
            + " 2-2V6c0-1.1-.9-2-2-2h-3.17L15 2H9zm3 15c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z";
    static final String SOL = "M7 4h10l5 16H2zM8.5 6l-1.6 5H11V6zM13 6v5h4.1l-1.6-5zM6.3 13l-1.6 5H11v-5zM13 13v5h6.3l-1.6-5z";
    static final String OEIL = "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17c-2.76"
            + " 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5zm0-8c-1.66 0-3 1.34-3 3s1.34 3 3 3 3-1.34 3-3-1.34-3-3-3z";
    static final String GLOBE = "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zm6.93"
            + " 6h-2.95c-.32-1.25-.78-2.45-1.38-3.56 1.84.63 3.37 1.91 4.33 3.56zM12 4.04c.83 1.2 1.48 2.53 1.91 3.96h-3.82c.43-1.43"
            + " 1.08-2.76 1.91-3.96zM4.26 14C4.1 13.36 4 12.69 4 12s.1-1.36.26-2h3.38c-.08.66-.14 1.32-.14 2 0 .68.06 1.34.14 2H4.26zm.82"
            + " 2h2.95c.32 1.25.78 2.45 1.38 3.56-1.84-.63-3.37-1.9-4.33-3.56zm2.95-8H5.08c.96-1.66 2.49-2.93 4.33-3.56C8.81 5.55 8.35 6.75"
            + " 8.03 8zM12 19.96c-.83-1.2-1.48-2.53-1.91-3.96h3.82c-.43 1.43-1.08 2.76-1.91 3.96zM14.34 14H9.66c-.09-.66-.16-1.32-.16-2"
            + " 0-.68.07-1.35.16-2h4.68c.09.65.16 1.32.16 2 0 .68-.07 1.34-.16 2zm.25 5.56c.6-1.11 1.06-2.31 1.38-3.56h2.95c-.96 1.65-2.49"
            + " 2.93-4.33 3.56zM16.36 14c.08-.66.14-1.32.14-2 0-.68-.06-1.34-.14-2h3.38c.16.64.26 1.31.26 2s-.1 1.36-.26 2h-3.38z";

    static final String ROUE = "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22"
            + "l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94"
            + "l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61"
            + "l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54"
            + "c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58z"
            + "M12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z";

    Ruban() {
        getStyleClass().add("ruban");
    }

    /** Trait entre deux groupes de boutons. */
    void separer() {
        getItems().add(new Separator());
    }

    /** @param nom sur deux lignes, pour que tout tienne dans la largeur */
    Button ajouter(String nom, String icone, String bulle, MenuItem commande) {
        Button b = new Button();
        b.setOnAction(e -> commande.fire());
        b.disableProperty().bind(commande.disableProperty());
        presenter(b, nom, icone, commande.getAccelerator() == null ? bulle : bulle + " (" + commande.getAccelerator().getDisplayText() + ")");
        return b;
    }

    /** Bouton sans nom, à placer hors du ruban. */
    static Button seul(String nom, String icone, MenuItem commande) {
        Button b = new Button();
        habiller(b, nom, icone);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.setAccessibleText(nom);
        b.getStyleClass().add("outil-seul");
        b.setTooltip(new Tooltip(nom));
        b.setOnAction(e -> commande.fire());
        b.disableProperty().bind(commande.disableProperty());
        return b;
    }

    /** Les commandes d'un sous-menu, qui n'apparaissent que là où elles ont un sens. */
    MenuButton ajouter(String nom, String icone, String bulle, Menu menu) {
        MenuButton b = new MenuButton();
        for (MenuItem commande : menu.getItems()) {
            MenuItem copie = new MenuItem(commande.getText());           // une commande ne peut pas être dans deux menus
            copie.setOnAction(e -> commande.fire());
            copie.disableProperty().bind(commande.disableProperty());
            b.getItems().add(copie);
        }
        b.disableProperty().bind(b.getItems().stream().map(i -> Bindings.createBooleanBinding(i::isDisable, i.disableProperty()))
                .reduce(Bindings::and).orElseThrow());
        presenter(b, nom, icone, bulle);
        b.visibleProperty().bind(menu.visibleProperty());
        b.managedProperty().bind(b.visibleProperty());
        return b;
    }

    /** Bouton qui reste enfoncé tant que l'outil sert. */
    void ajouter(String nom, String icone, String bulle, ToggleButton outil) {
        presenter(outil, nom, icone, bulle);
    }

    private void presenter(ButtonBase b, String nom, String icone, String bulle) {
        habiller(b, nom, icone);
        Tooltip t = new Tooltip(bulle);
        t.setWrapText(true);
        t.setMaxWidth(340);
        b.setTooltip(t);
        getItems().add(b);
    }

    private static void habiller(Labeled b, String nom, String icone) {
        b.setText(nom);
        b.setAccessibleText(nom.replace('\n', ' '));
        b.setTextAlignment(TextAlignment.CENTER);
        b.setAlignment(Pos.TOP_CENTER);
        b.setMaxHeight(Double.MAX_VALUE);
        b.setContentDisplay(ContentDisplay.TOP);
        b.setGraphic(dessin(icone));
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.getStyleClass().add("outil");
    }

    private static Node dessin(String trace) {
        SVGPath s = new SVGPath();
        s.setContent(trace);
        s.setFillRule(FillRule.EVEN_ODD);
        s.getStyleClass().add("icone");
        StackPane cadre = new StackPane(s);                 // même place pour tous, quel que soit le dessin
        // Les tracés sont dessinés dans un carré de 24 : le centrage de StackPane décalerait les dessins dissymétriques.
        s.setManaged(false);
        cadre.setMinSize(24, 24);
        cadre.setMaxSize(24, 24);
        return cadre;
    }
}
