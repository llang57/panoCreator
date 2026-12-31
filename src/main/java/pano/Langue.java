package pano;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Langue des textes affichés. Le texte français reste dans le code et sert de clé : {@code anglais.txt} donne sa traduction.
 * Une liste fixe ({@code enum}) garde son libellé français et ne le traduit qu'à l'affichage, car la langue peut changer.
 */
enum Langue {
    SYSTEME("Comme l'ordinateur"), FRANCAIS("Français"), ANGLAIS("English");

    /** Relevée avant tout changement par {@link #appliquer}. */
    private static final String ORDINATEUR = Locale.getDefault().getLanguage();
    /** Traduction anglaise de chaque texte français. */
    static final Map<String, String> TRADUCTIONS = lire();
    private static volatile boolean anglais;

    /** Nom de la langue, montré dans les paramètres. */
    final String libelle;

    Langue(String libelle) {
        this.libelle = libelle;
    }

    /** Vaut pour les fenêtres créées ensuite. */
    static void appliquer(Langue choix) {
        anglais = choix.enAnglais();
        Locale.setDefault(anglais ? Locale.UK : Locale.FRANCE);          // boutons fournis par JavaFX
    }

    /** L'anglais sert aussi à ceux qui n'ont ni l'un ni l'autre. */
    boolean enAnglais() {
        return this == ANGLAIS || this == SYSTEME && !ORDINATEUR.equals("fr");
    }

    /** Vrai si le programme est en anglais. */
    static boolean anglais() {
        return anglais;
    }

    /**
     * Texte à afficher. Les espaces du début et de la fin, qui relient deux phrases, ne font pas partie de la clé.
     *
     * @param texte   en français, où {0}, {1}… marquent la place des valeurs ; après une barre verticale, une précision non affichée
     *                pour un mot qui se traduit de deux façons
     */
    static String t(String texte, Object... valeurs) {
        String cle = texte.strip(), francais = sansPrecision(cle), r = anglais ? TRADUCTIONS.getOrDefault(cle, francais) : francais;
        if (cle.length() < texte.length()) {
            int debut = texte.indexOf(cle);
            r = texte.substring(0, debut) + r + texte.substring(debut + cle.length());
        }
        if (valeurs.length == 0) return r;
        StringBuilder sortie = new StringBuilder();                      // en une passe : une valeur peut contenir des accolades
        for (int i = 0; i < r.length(); i++) {
            if (r.charAt(i) == '{' && i + 2 < r.length() && r.charAt(i + 2) == '}' && Character.isDigit(r.charAt(i + 1))) {
                sortie.append(valeurs[r.charAt(i + 1) - '0']);
                i += 2;
            } else sortie.append(r.charAt(i));
        }
        return sortie.toString();
    }

    private static String sansPrecision(String cle) {
        int barre = cle.indexOf('|');
        return barre < 0 ? cle : cle.substring(0, barre);
    }

    /** Avec une décimale. Écrit nous-mêmes : le Java livré avec le programme ne connaît pas les nombres français. */
    static String decimal(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return anglais ? s : s.replace('.', ',');
    }

    /** Une ligne en français, sa traduction, une ligne vide ; « \n » y marque un retour à la ligne. */
    private static Map<String, String> lire() {
        try (InputStream flux = Langue.class.getResourceAsStream("anglais.txt")) {
            List<String> lignes = new String(flux.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank() && !l.startsWith("#")).toList();
            Map<String, String> table = new HashMap<>();
            for (int i = 0; i + 1 < lignes.size(); i += 2)
                table.put(lignes.get(i).strip().replace("\\n", "\n"), lignes.get(i + 1).strip().replace("\\n", "\n"));
            return table;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
