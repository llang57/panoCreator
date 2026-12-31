package pano;

import java.util.prefs.Preferences;

/** Préférences du programme, gardées d'une fois sur l'autre et communes à tous les panoramas. */
final class Parametres {

    /** Les tests ont les leurs : ils ne doivent pas changer celles de l'utilisateur. */
    private static final Preferences PREFERENCES = Preferences.userRoot().node(System.getProperty("pano.preferences", "panocreator"));
    private static final String THEME = "theme", LANGUE = "langue", CARTE = "carteGraphique", A_PROPOS = "aProposAuDemarrage";

    private Parametres() {
    }

    /** Thème choisi, celui de l'ordinateur au départ. */
    static Theme theme() {
        String nom = PREFERENCES.get(THEME, "");
        for (Theme t : Theme.values()) if (t.name().equals(nom)) return t;
        return Theme.SYSTEME;
    }

    /** Enregistre le thème. */
    static void theme(Theme t) {
        PREFERENCES.put(THEME, t.name());
    }

    /** Langue choisie, celle de l'ordinateur au départ. */
    static Langue langue() {
        String nom = PREFERENCES.get(LANGUE, "");
        for (Langue l : Langue.values()) if (l.name().equals(nom)) return l;
        return Langue.SYSTEME;
    }

    /** Enregistre la langue. */
    static void langue(Langue l) {
        PREFERENCES.put(LANGUE, l.name());
    }

    /** Vrai si la carte graphique peut servir ; c'est le choix de départ. */
    static boolean carteGraphique() {
        return PREFERENCES.getBoolean(CARTE, true);
    }

    /** Enregistre le choix de la carte graphique. */
    static void carteGraphique(boolean oui) {
        PREFERENCES.putBoolean(CARTE, oui);
    }

    /** Vrai si « À propos » s'ouvre au démarrage ; c'est le choix de départ. */
    static boolean aProposAuDemarrage() {
        return PREFERENCES.getBoolean(A_PROPOS, true);
    }

    /** Enregistre l'ouverture de « À propos ». */
    static void aProposAuDemarrage(boolean oui) {
        PREFERENCES.putBoolean(A_PROPOS, oui);
    }
}
