package pano;

import com.drew.lang.Rational;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Valeurs relevées dans de vrais fichiers. */
class IndiceObjectifTest {

    private final Metadata exif = new Metadata();
    private final ExifSubIFDDirectory prise = new ExifSubIFDDirectory();

    IndiceObjectifTest() {
        exif.addDirectory(prise);
    }

    @Test
    void litLEquivalent24x36() {
        prise.setInt(ExifDirectoryBase.TAG_FOCAL_LENGTH, 50);                         // Sony Alpha 700
        prise.setInt(ExifDirectoryBase.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH, 75);
        IndiceObjectif indice = IndiceObjectif.lire(exif, 4272, 2848);
        assertEquals(75, indice.equivalente(), 0.3);
        assertNull(indice.type());
        assertFalse(indice.impose());
    }

    /** L'équivalence porte sur la diagonale : un téléphone annoncé à 26 mm est un peu moins large qu'un 24×36. */
    @Test
    void tientCompteDuFormat() {
        prise.setInt(ExifDirectoryBase.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH, 26);
        assertEquals(0.751, IndiceObjectif.lire(exif, 4032, 3024).focale(), 0.002);
        assertEquals(0.751, IndiceObjectif.lire(exif, 3024, 4032).focale(), 0.002);
    }

    @Test
    void deduitLaTailleDuCapteur() {
        prise.setInt(ExifDirectoryBase.TAG_FOCAL_LENGTH, 25);                         // Canon 40D, sans équivalent 24×36
        prise.setRational(ExifDirectoryBase.TAG_FOCAL_PLANE_X_RESOLUTION, new Rational(324000, 73));
        prise.setInt(ExifDirectoryBase.TAG_FOCAL_PLANE_RESOLUTION_UNIT, 2);
        assertEquals(1.124, IndiceObjectif.lire(exif, 3888, 2592).focale(), 0.002);
        assertFalse(IndiceObjectif.lire(exif, 1200, 800).focaleConnue(), "photo réduite : taille d'origine inconnue");
        prise.setInt(ExifDirectoryBase.TAG_EXIF_IMAGE_WIDTH, 3888);
        assertEquals(1.124, IndiceObjectif.lire(exif, 1200, 800).focale(), 0.002);
    }

    @Test
    void reconnaitUnFisheyeASonNom() {
        prise.setString(ExifDirectoryBase.TAG_LENS_MODEL, "DT 16mm F2.8 Fisheye");
        assertEquals(Objectif.Type.EQUISOLIDE, IndiceObjectif.lire(exif, 6000, 4000).type());
        prise.setString(ExifDirectoryBase.TAG_LENS_MODEL, "Canon EF 50mm f/1.8 or Sigma 8mm Fisheye");
        assertNull(IndiceObjectif.lire(exif, 6000, 4000).type());
    }

    /** Un objectif manuel annonce souvent 0 mm. */
    @Test
    void ignoreUneFocaleNulle() {
        prise.setInt(ExifDirectoryBase.TAG_FOCAL_LENGTH, 0);
        prise.setInt(ExifDirectoryBase.TAG_35MM_FILM_EQUIV_FOCAL_LENGTH, 0);
        assertEquals(IndiceObjectif.INCONNU, IndiceObjectif.lire(exif, 6000, 4000));
    }
}
