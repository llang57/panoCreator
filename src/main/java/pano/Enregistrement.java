package pano;

import static pano.Langue.t;

import org.bytedeco.opencv.opencv_core.Rect;

import java.nio.file.Path;
import java.util.List;

/**
 * Choix faits pour l'enregistrement.
 *
 * @param qualite   du JPEG, de 1 à 100
 * @param seizeBits garde les 16 bits par couleur, si les photos et le format le permettent
 * @param largeur   en pixels, pour {@link Taille#LIBRE} seulement
 * @param informations reporte la date, l'appareil et le lieu des photos
 */
record Enregistrement(Format format, int qualite, Compression compression, boolean seizeBits, Taille taille, int largeur,
                      Limites limites, boolean informations) {

    /** Garde la date, l'appareil et le lieu des photos. */
    Enregistrement(Format format, int qualite, Compression compression, boolean seizeBits, Taille taille, int largeur, Limites limites) {
        this(format, qualite, compression, seizeBits, taille, largeur, limites, true);
    }

    /** Types de fichier proposés. */
    enum Format {
        JPEG("JPEG : pour partager, imprimer ou publier", "Image JPEG", "jpg", "jpeg"),
        TIFF("TIFF : pour la retouche", "Image TIFF", "tif", "tiff"),
        PNG("PNG : sans perte", "Image PNG", "png");

        /** Nom montré par la fenêtre de choix du fichier. */
        final String nom;
        /** Extensions reconnues ; la première est ajoutée au nom saisi. */
        final List<String> extensions;
        private final String libelle;

        Format(String libelle, String nom, String... extensions) {
            this.libelle = libelle;
            this.nom = nom;
            this.extensions = List.of(extensions);
        }

        /** JPEG si l'extension est inconnue. */
        static Format de(Path fichier) {
            for (Format f : values()) if (f.extensions.contains(ImageService.extension(fichier))) return f;
            return JPEG;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /** Sans effet sur la qualité ; numéros des méthodes TIFF, puis effort du PNG. */
    enum Compression {
        AUCUNE("Aucune : rapide, fichier lourd", 1, 0), NORMALE("Normale", 5, 3), FORTE("Forte : plus lente, fichier plus petit", 8, 9);

        /** Valeurs attendues par OpenCV pour chacun des deux formats. */
        final int tiff, png;
        private final String libelle;

        Compression(String libelle, int tiff, int png) {
            this.libelle = libelle;
            this.tiff = tiff;
            this.png = png;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /** Tailles proposées. */
    enum Taille {
        REELLE("Taille réelle", 0), DETAILS("Gigapixel : tous les détails des photos", 0), GRANDE("Grande : 8192 pixels", 8192), ECRAN("Écran 4K : 3840 pixels", 3840),
        PARTAGE("E-mail ou réseaux sociaux : 1920 pixels", 1920), LIBRE("Autre largeur…", 0);

        /** Plus grand côté, 0 si la taille ne l'impose pas. */
        final int cote;
        private final String libelle;

        Taille(String libelle, int cote) {
            this.libelle = libelle;
            this.cote = cote;
        }

        @Override
        public String toString() {
            return t(libelle);
        }
    }

    /** Position des quatre bords dans l'image, de 0 à 1 depuis le coin en haut à gauche. */
    record Limites(double gauche, double haut, double droite, double bas) {

        static final Limites ENTIERES = new Limites(0, 0, 1, 1);

        /** Partie gardée d'une image de {@code l} × {@code h} pixels, d'au moins un pixel. */
        Rect dans(int l, int h) {
            int x = Math.clamp(Math.round(gauche * l), 0, l - 1), y = Math.clamp(Math.round(haut * h), 0, h - 1);
            return new Rect(x, y, Math.clamp(Math.round(droite * l), x + 1, l) - x, Math.clamp(Math.round(bas * h), y + 1, h) - y);
        }
    }

    /** Réglages de départ : meilleure qualité, taille réelle, image entière. */
    static Enregistrement parDefaut(Format format) {
        return new Enregistrement(format, 95, Compression.NORMALE, true, Taille.REELLE, 0, Limites.ENTIERES);
    }

    /** Mêmes réglages, avec d'autres limites. */
    Enregistrement avec(Limites autres) {
        return new Enregistrement(format, qualite, compression, seizeBits, taille, largeur, autres, informations);
    }

    /** Taille du fichier qui garde tous les détails d'une image de cette taille, dans ce que permet le format. */
    int[] detaillee(int[] tout) {
        double l = (limites.droite() - limites.gauche()) * tout[0], h = (limites.bas() - limites.haut()) * tout[1];
        double echelle = format != Format.JPEG ? 1 : Math.min(1, Math.min(Ecrivain.COTE_JPEG / Math.max(l, h), Math.sqrt(Ecrivain.PIXELS_JPEG / (l * h))));
        return new int[]{(int) Math.round(l * echelle), (int) Math.round(h * echelle)};
    }

    /** Taille du fichier pour une image déjà découpée. Jamais agrandie : cela n'ajouterait aucun détail. */
    int[] reduire(int l, int h) {
        double echelle = Math.min(1, taille == Taille.LIBRE ? (double) largeur / l
                : taille.cote == 0 ? 1 : (double) taille.cote / Math.max(l, h));
        if (echelle == 1) return new int[]{l, h};
        // Largeur paire : une sphère complète doit rester exactement deux fois plus large que haute.
        int reduite = Math.max(2, 2 * (int) Math.round(l * echelle / 2));
        return new int[]{reduite, Math.max(1, (int) Math.round((double) reduite * h / l))};
    }
}
