package pano;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Choix des panoramas d'un traitement par lots et du nom de leurs fichiers. */
final class Lots {

    private Lots() {
    }

    /** Un projet, ou un dossier d'au moins deux photos ; un dossier peut aussi réunir un sous-dossier par panorama. */
    static List<Path> trouver(Path source) throws IOException {
        if (!Files.isDirectory(source))
            return ImageService.extension(source).equals(Projet.EXTENSION) ? List.of(source) : List.of();
        List<Path> trouves = new ArrayList<>();
        if (photos(source).size() >= 2) trouves.add(source);
        try (DirectoryStream<Path> contenu = Files.newDirectoryStream(source, Files::isDirectory)) {
            List<Path> dossiers = new ArrayList<>();
            contenu.forEach(dossiers::add);
            dossiers.sort(null);
            for (Path d : dossiers) if (photos(d).size() >= 2) trouves.add(d);
        }
        return trouves;
    }

    /** Photos d'un dossier, sans ses sous-dossiers. */
    static List<Path> photos(Path dossier) throws IOException {
        try (var contenu = Files.list(dossier)) {
            return MainController.sansDoublonsRaw(contenu.filter(Files::isRegularFile)
                    .filter(f -> ImageService.EXTENSIONS.contains(ImageService.extension(f))).sorted().toList());
        } catch (java.nio.file.AccessDeniedException e) {
            return List.of();
        }
    }

    /** À côté de la source, et non dedans : le résultat ne sera pas repris pour une photo. Ne remplace aucun fichier. */
    static Path destination(Path source, Enregistrement.Format format) {
        Path absolue = source.toAbsolutePath().normalize(), dossier = absolue.getParent() == null ? absolue : absolue.getParent();
        String nom = absolue.getFileName() == null ? "panorama" : absolue.getFileName().toString();
        if (nom.endsWith("." + Projet.EXTENSION)) nom = nom.substring(0, nom.length() - Projet.EXTENSION.length() - 1);
        String extension = "." + format.extensions.getFirst();
        Path libre = dossier.resolve(nom + extension);
        for (int k = 2; Files.exists(libre); k++) libre = dossier.resolve(nom + " (" + k + ")" + extension);
        return libre;
    }
}
