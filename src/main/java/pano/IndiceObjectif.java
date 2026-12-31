package pano;

import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.Tag;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;

import java.util.regex.Pattern;

/**
 * Ce que l'on sait d'un objectif avant tout calcul, d'après l'EXIF ou l'utilisateur.
 *
 * @param type   RECTILIGNE, EQUISOLIDE pour n'importe quel fisheye, ou null si on l'ignore
 * @param focale en fraction du grand côté de la photo, 0 si on l'ignore
 * @param impose vrai si l'utilisateur l'a indiqué ; l'EXIF, faux sur une photo recadrée, ne fait qu'orienter la recherche
 */
record IndiceObjectif(Objectif.Type type, double focale, boolean impose) {

    static final IndiceObjectif INCONNU = new IndiceObjectif(null, 0, false);

    private static final double GRAND_COTE_24X36 = 36, DIAGONALE_24X36 = 43.27;
    /** Marge sur la focale : arrondis, respiration de l'objectif à la mise au point, correction de la distorsion. */
    private static final double TOLERANCE = Math.log(1.18);
    private static final Pattern FISHEYE = Pattern.compile("fish.?eye", Pattern.CASE_INSENSITIVE);

    /** @param equivalente focale équivalente en 24×36, en millimètres, ou 0 */
    static IndiceObjectif choisi(Objectif.Type type, double equivalente) {
        return new IndiceObjectif(type, equivalente / GRAND_COTE_24X36, true);
    }

    /** Type et focale tirés des métadonnées, dans la mesure où elles les donnent. */
    static IndiceObjectif lire(Metadata exif, int largeur, int hauteur) {
        double focale = 0, reelle = 0, diagonale = 0;
        Objectif.Type type = null;
        for (Directory d : exif.getDirectories()) {
            for (Tag balise : d.getTags()) {           // les notes du fabricant nomment aussi l'objectif
                if (balise.getTagName().contains("Lens") && fisheye(balise.getDescription())) type = Objectif.Type.EQUISOLIDE;
                if (balise.getTagName().equals("Focal Plane Diagonal")) diagonale = nombre(d, balise.getTagType());   // Olympus
            }
            if (!(d instanceof ExifIFD0Directory || d instanceof ExifSubIFDDirectory)) continue;
            if (focale == 0) focale = focale(d, largeur, hauteur);
            if (reelle == 0) reelle = nombre(d, ExifDirectoryBase.TAG_FOCAL_LENGTH);
        }
        if (focale == 0 && diagonale > 0) focale = surDiagonale(reelle / diagonale, largeur, hauteur);
        return focale < 0.1 || focale > 60 ? new IndiceObjectif(type, 0, false) : new IndiceObjectif(type, focale, false);
    }

    /** Un numéro d'objectif partagé par plusieurs modèles (« A or B ») ne prouve rien. */
    private static boolean fisheye(String nom) {
        return nom != null && FISHEYE.matcher(nom).find() && !nom.contains(" or ");
    }

    private static double focale(Directory d, int largeur, int hauteur) {
        double equivalente = nombre(d, ExifDirectoryBase.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH);
        // L'équivalence porte sur la diagonale : l'écart compte pour les capteurs 4/3.
        if (equivalente > 0) return surDiagonale(equivalente / DIAGONALE_24X36, largeur, hauteur);

        double unite = switch ((int) nombre(d, ExifDirectoryBase.TAG_FOCAL_PLANE_RESOLUTION_UNIT)) {
            case 2 -> 25.4;
            case 3 -> 10;
            default -> 0;
        };
        double pixels = Math.max(nombre(d, ExifDirectoryBase.TAG_EXIF_IMAGE_WIDTH), nombre(d, ExifDirectoryBase.TAG_EXIF_IMAGE_HEIGHT));
        // Sans la taille d'origine, on suppose la photo non réduite, sauf si le capteur calculé est invraisemblable.
        double minimum = pixels > 0 ? 3 : 20;
        double capteur = (pixels > 0 ? pixels : Math.max(largeur, hauteur))
                / nombre(d, ExifDirectoryBase.TAG_FOCAL_PLANE_X_RESOLUTION) * unite;
        return capteur > minimum && capteur < 70 ? nombre(d, ExifDirectoryBase.TAG_FOCAL_LENGTH) / capteur : 0;
    }

    private static double surDiagonale(double rapport, int largeur, int hauteur) {
        return rapport * Math.hypot(largeur, hauteur) / Math.max(largeur, hauteur);
    }

    private static double nombre(Directory d, int balise) {
        Double v = d.getDoubleObject(balise);
        return v == null || v.isNaN() || v.isInfinite() ? 0 : v;
    }

    /** Vrai si la focale est connue. */
    boolean focaleConnue() {
        return focale > 0;
    }

    /** Focale équivalente en 24×36, en millimètres. */
    double equivalente() {
        return focale * GRAND_COTE_24X36;
    }

    /** Vrai si l'objectif trouvé s'accorde avec cet indice, à la tolérance près. */
    boolean accepte(Objectif o) {
        return (type == null || (type == Objectif.Type.RECTILIGNE) == (o.type() == Objectif.Type.RECTILIGNE))
                && (!focaleConnue() || Math.abs(Math.log(o.focale() / focale)) < TOLERANCE);
    }
}
