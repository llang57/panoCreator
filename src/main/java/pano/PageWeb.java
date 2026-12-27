package pano;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;

/**
 * Page web qui montre un panorama de l'intérieur. Tout est dans un seul fichier, image comprise : les navigateurs
 * refusent à une page ouverte depuis le disque de lire une image voisine, et un fichier seul ne se perd pas.
 */
final class PageWeb {

    private PageWeb() {
    }

    static void ecrire(Path page, String titre, byte[] jpeg, Champ champ) throws IOException {
        String modele;
        try (InputStream flux = PageWeb.class.getResourceAsStream("page.html")) {
            modele = new String(flux.readAllBytes(), StandardCharsets.UTF_8);
        }
        modele = modele.replace("@TITRE@", echapper(titre)).replace("@CHAMP@", "[%d, %d, %d, %d, %d]"
                .formatted(champ.total(), champ.gauche(), champ.haut(), champ.largeur(), champ.hauteur()));
        int place = modele.indexOf("@IMAGE@");
        Path dossier = page.toAbsolutePath().getParent(), provisoire = Files.createTempFile(dossier, "page", ".tmp");
        try {
            try (Writer sortie = Files.newBufferedWriter(provisoire)) {
                sortie.write(modele, 0, place);
                sortie.write(Base64.getEncoder().encodeToString(jpeg));
                sortie.write(modele, place + "@IMAGE@".length(), modele.length() - place - "@IMAGE@".length());
            }
            Files.move(provisoire, page, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(provisoire);
        }
    }

    private static String echapper(String texte) {
        return texte.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("@", "&#64;");
    }
}
