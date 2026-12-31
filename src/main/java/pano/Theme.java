package pano;

import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.collections.ListChangeListener;
import javafx.scene.Scene;
import javafx.stage.PopupWindow;
import javafx.stage.Window;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/** Couleurs de toutes les fenêtres, y compris celles qui s'ouvriront plus tard. */
enum Theme {
    SYSTEME("Comme l'ordinateur"), CLAIR("Clair"), SOMBRE("Sombre");

    private static final String FEUILLE = Theme.class.getResource("sombre.css").toExternalForm();
    private static final ReadOnlyBooleanWrapper SOMBRE_AFFICHE = new ReadOnlyBooleanWrapper();
    private static Theme choisi = SYSTEME;
    private static boolean suivi;

    /** Nom montré dans les paramètres. */
    final String libelle;

    Theme(String libelle) {
        this.libelle = libelle;
    }

    /** Choix de l'utilisateur, qui peut être celui de l'ordinateur. */
    static Theme choisi() {
        return choisi;
    }

    /** Pour ce que les feuilles de style n'atteignent pas, comme une page web. */
    static ReadOnlyBooleanProperty sombre() {
        return SOMBRE_AFFICHE.getReadOnlyProperty();
    }

    /** Habille toutes les fenêtres, ouvertes ou à venir. */
    static void appliquer(Theme t) {
        choisi = t;
        if (!suivi) {
            suivi = true;
            Platform.getPreferences().colorSchemeProperty().addListener((o, avant, apres) -> actualiser());
            Window.getWindows().addListener((ListChangeListener<Window>) c -> {
                while (c.next()) c.getAddedSubList().forEach(Theme::habiller);
            });
        }
        actualiser();
    }

    private static void actualiser() {
        SOMBRE_AFFICHE.set(choisi == SOMBRE || choisi == SYSTEME && Platform.getPreferences().getColorScheme() == ColorScheme.DARK);
        Window.getWindows().forEach(Theme::habiller);
    }

    private static void habiller(Window fenetre) {
        Scene scene = fenetre.getScene();
        if (scene == null || fenetre instanceof PopupWindow) return;       // menus et bulles suivent la fenêtre qui les ouvre
        scene.getStylesheets().remove(FEUILLE);
        if (SOMBRE_AFFICHE.get()) scene.getStylesheets().add(FEUILLE);     // en dernier, pour l'emporter
        if (BarreDeTitre.ATTRIBUT != null) Platform.runLater(() -> BarreDeTitre.assombrir(SOMBRE_AFFICHE.get()));      // une fois la fenêtre créée
    }

    /** JavaFX laisse claire la barre de titre de Windows : on demande nous-mêmes au système de l'assombrir. */
    private static final class BarreDeTitre {
        private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
        static final MethodHandle ATTRIBUT = chercher();

        private static MethodHandle chercher() {
            if (!System.getProperty("os.name").startsWith("Windows")) return null;
            try {
                return Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup("dwmapi", Arena.global()).find("DwmSetWindowAttribute").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            } catch (Throwable e) {
                return null;                                    // simple question d'apparence
            }
        }

        static void assombrir(boolean oui) {
            try (Arena memoire = Arena.ofConfined()) {
                MemorySegment valeur = memoire.allocateFrom(ValueLayout.JAVA_INT, oui ? 1 : 0);
                for (var f : com.sun.glass.ui.Window.getWindows()) {
                    int ignore = (int) ATTRIBUT.invokeExact(MemorySegment.ofAddress(f.getNativeWindow()), DWMWA_USE_IMMERSIVE_DARK_MODE, valeur, 4);
                }
            } catch (Throwable e) {
                // Une ancienne version de Windows garde sa barre claire.
            }
        }
    }
}
