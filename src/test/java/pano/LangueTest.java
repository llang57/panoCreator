package pano;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LangueTest {

    private static final String MOT = "\"(?:[^\"\\\\\n]|\\\\.)*\"";
    /** Textes mis bout à bout, ou bloc de texte. */
    private static final Pattern TEXTE = Pattern.compile("(?s)(\\bt\\(\\s*)?(?:\"\"\"\n(.*?)\"\"\"|(" + MOT + "(?:\\s*\\+\\s*" + MOT + ")*))");
    private static final Pattern VALEUR = Pattern.compile("\\{\\d}");
    /** Écrits pour les développeurs, inscrits dans un fichier, ou déjà dans les deux langues. */
    private static final Set<String> INTERNES = Set.of("Carte graphique inutilisable, calcul sur le processeur : ", "Carte graphique inutilisable : ",
            "Profil de couleur ignoré : ", "Zone à recouvrir", " : bibliothèques natives chargées.",
            "Le changement se fera au prochain démarrage du programme.\nThe change will take effect the next time you start the program.");

    @AfterEach
    void enFrancais() {
        Langue.appliquer(Langue.FRANCAIS);
    }

    @Test
    void toutEstTraduit() throws IOException {
        Set<String> employes = new HashSet<>();
        List<String> oublies = new ArrayList<>();
        try (Stream<Path> sources = Files.list(Path.of("src/main/java/pano"))) {
            for (Path source : sources.toList()) {
                String code = Files.readString(source).replace("\r\n", "\n").replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "");
                for (Matcher m = TEXTE.matcher(code); m.find(); ) {
                    String texte = m.group(2) != null ? m.group(2).stripIndent() : reunir(m.group(3));
                    employes.add(texte.strip());
                    boolean francais = Pattern.compile("[À-ÖØ-öø-ÿ«…]").matcher(texte).find();
                    if ((m.group(1) != null || francais) && !Langue.TRADUCTIONS.containsKey(texte.strip()) && !INTERNES.contains(texte))
                        oublies.add(source.getFileName() + " : " + texte);
                }
            }
        }
        for (String nom : List.of("page.html", "page-tuiles.html")) {
            String page = Files.readString(Path.of("src/main/resources/pano", nom));
            for (Matcher m = Pattern.compile("\\{\\{(.+?)}}").matcher(page); m.find(); ) {
                employes.add(m.group(1));
                if (!Langue.TRADUCTIONS.containsKey(m.group(1))) oublies.add(nom + " : " + m.group(1));
            }
        }
        assertEquals(List.of(), oublies, "à ajouter dans anglais.txt");
        assertEquals(List.of(), Langue.TRADUCTIONS.keySet().stream().filter(k -> !employes.contains(k)).toList(), "à retirer d'anglais.txt");
    }

    @Test
    void lesTraductionsGardentLesValeurs() {
        Langue.TRADUCTIONS.forEach((francais, anglais) -> {
            assertEquals(valeurs(francais), valeurs(anglais), francais);
            assertTrue(!anglais.contains("«") && !anglais.contains(" :"), "ponctuation française : " + anglais);
        });
    }

    @Test
    void traduitAuMomentDeLAffichage() {
        assertEquals("Tout retirer", Langue.t("Tout retirer"));
        assertEquals("Annuler", Langue.t("Annuler|renoncer"));
        assertEquals("12,5", Langue.decimal(12.5));
        Langue.appliquer(Langue.ANGLAIS);
        assertEquals("Undo", Langue.t("Annuler"));
        assertEquals("Cancel", Langue.t("Annuler|renoncer"));
        assertEquals(" Files not found: {0}, 100%.", " " + Langue.t("Fichiers introuvables : {0}.", "{0}, 100%"), "une valeur est reprise telle quelle");
        assertEquals("  (not placed)", Langue.t("  (non placée)"), "les espaces qui relient deux textes restent");
        assertEquals("12.5", Langue.decimal(12.5));
        assertEquals("3.0", Langue.decimal(3));
        assertEquals("Little planet", ProjectionSortie.PLANETE.toString());
        assertEquals("Document or wall, flat", MainView.Type.PLAT.toString());
    }

    private static List<String> valeurs(String texte) {
        return VALEUR.matcher(texte).results().map(r -> r.group()).sorted().toList();
    }

    private static String reunir(String litteraux) {
        StringBuilder s = new StringBuilder();
        for (Matcher m = Pattern.compile(MOT).matcher(litteraux); m.find(); ) s.append(m.group(), 1, m.group().length() - 1);
        return s.toString().translateEscapes();
    }
}
