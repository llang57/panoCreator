package pano;

import java.util.prefs.Preferences;

/** Préférences du programme, gardées d'une fois sur l'autre et communes à tous les panoramas. */
final class Parametres {

    /** Les tests ont les leurs : ils ne doivent pas changer celles de l'utilisateur. */
    private static final Preferences PREFERENCES = Preferences.userRoot().node(System.getProperty("pano.preferences", "panocreator"));
    private static final String THEME = "theme", LANGUE = "langue", CARTE = "carteGraphique", A_PROPOS = "aProposAuDemarrage";

    private Parametres() {
    }

    static Theme theme() {
        String nom = PREFERENCES.get(THEME, "");
        for (Theme t : Theme.values()) if (t.name().equals(nom)) return t;
        return Theme.SYSTEME;
    }

    static void theme(Theme t) {
        PREFERENCES.put(THEME, t.name());
    }

    static Langue langue() {
        String nom = PREFERENCES.get(LANGUE, "");
        for (Langue l : Langue.values()) if (l.name().equals(nom)) return l;
        return Langue.SYSTEME;
    }

    static void langue(Langue l) {
        PREFERENCES.put(LANGUE, l.name());
    }

    static boolean carteGraphique() {
        return PREFERENCES.getBoolean(CARTE, true);
    }

    static void carteGraphique(boolean oui) {
        PREFERENCES.putBoolean(CARTE, oui);
    }

    static boolean aProposAuDemarrage() {
        return PREFERENCES.getBoolean(A_PROPOS, true);
    }

    static void aProposAuDemarrage(boolean oui) {
        PREFERENCES.putBoolean(A_PROPOS, oui);
    }
}
