package pano;

import com.drew.imaging.ImageMetadataReader;
import com.drew.lang.GeoLocation;
import com.drew.lang.Rational;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.GpsDirectory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.zip.CRC32;

/**
 * Informations de prise de vue reportées des photos au panorama. Un champ inconnu, ou qui diffère d'une photo à
 * l'autre, est null.
 *
 * @param date au format EXIF, « 2026:12:28 14:05:00 »
 * @param lieu latitude, longitude, et altitude ou NaN
 */
record Prise(String marque, String modele, String objectif, String date, Rational pose, Rational ouverture, Integer iso, double[] lieu) {

    static final Prise INCONNUE = new Prise(null, null, null, null, null, null, null, null);
    /** Au-delà, les photos ne viennent pas du même endroit : une moyenne n'aurait pas de sens. */
    private static final double ECART_LIEU = 0.01;

    /** Lit ces informations dans une photo ; ce qui manque reste vide. */
    static Prise lire(Path fichier) {
        try {
            Metadata m = ImageMetadataReader.readMetadata(fichier.toFile());
            GpsDirectory gps = m.getFirstDirectoryOfType(GpsDirectory.class);
            GeoLocation ici = gps == null ? null : gps.getGeoLocation();
            double[] lieu = ici == null || ici.isZero() ? null : new double[]{ici.getLatitude(), ici.getLongitude(), Double.NaN};
            if (lieu != null && gps.getDoubleObject(GpsDirectory.TAG_ALTITUDE) != null) {
                Integer dessous = gps.getInteger(GpsDirectory.TAG_ALTITUDE_REF);
                lieu[2] = gps.getDoubleObject(GpsDirectory.TAG_ALTITUDE) * (dessous != null && dessous == 1 ? -1 : 1);
            }
            return new Prise(texte(m, ExifIFD0Directory.TAG_MAKE), texte(m, ExifIFD0Directory.TAG_MODEL), texte(m, ExifSubIFDDirectory.TAG_LENS_MODEL),
                    texte(m, ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL), valeur(m, d -> d.getRational(ExifSubIFDDirectory.TAG_EXPOSURE_TIME)),
                    valeur(m, d -> d.getRational(ExifSubIFDDirectory.TAG_FNUMBER)), valeur(m, d -> d.getInteger(ExifSubIFDDirectory.TAG_ISO_EQUIVALENT)), lieu);
        } catch (Exception e) {                  // métadonnées absentes ou illisibles
            return INCONNUE;
        }
    }

    private static <T> T valeur(Metadata m, Function<Directory, T> lecture) {
        for (Directory d : m.getDirectories())
            if (d instanceof ExifIFD0Directory || d instanceof ExifSubIFDDirectory) {
                T v = lecture.apply(d);
                if (v != null) return v;
            }
        return null;
    }

    private static String texte(Metadata m, int balise) {
        String t = valeur(m, d -> d.getString(balise));
        return t == null || t.isBlank() ? null : t.strip();
    }

    /** Ce que des photos ont en commun ; la date est celle de la première prise. */
    static Prise commune(List<Prise> toutes) {
        String date = toutes.stream().map(Prise::date).filter(d -> d != null && d.matches("[12]\\d{3}:\\d\\d:\\d\\d \\d\\d:\\d\\d:\\d\\d")).min(Comparator.naturalOrder()).orElse(null);
        List<double[]> lieux = toutes.stream().map(Prise::lieu).filter(Objects::nonNull).toList();
        double[] lieu = null;
        if (!lieux.isEmpty() && lieux.stream().allMatch(p -> Math.abs(p[0] - lieux.getFirst()[0]) < ECART_LIEU && Math.abs(p[1] - lieux.getFirst()[1]) < ECART_LIEU)) {
            lieu = new double[3];
            for (int k = 0; k < 3; k++) {
                int c = k;
                lieu[k] = lieux.stream().mapToDouble(p -> p[c]).filter(v -> !Double.isNaN(v)).average().orElse(Double.NaN);
            }
        }
        return new Prise(meme(toutes, Prise::marque), meme(toutes, Prise::modele), meme(toutes, Prise::objectif), date,
                meme(toutes, Prise::pose), meme(toutes, Prise::ouverture), meme(toutes, Prise::iso), lieu);
    }

    private static <T> T meme(List<Prise> toutes, Function<Prise, T> champ) {
        List<T> valeurs = toutes.stream().map(champ).distinct().limit(2).toList();
        return valeurs.size() == 1 ? valeurs.getFirst() : null;
    }

    // ---- Écriture ----

    private static final short TEXTE = 2, COURT = 3, LONG = 4, RATIONNEL = 5, OCTET = 1, LIBRE = 7;

    private record Valeur(short type, int nombre, byte[] octets) {
    }

    /** L'EXIF ne connaît que l'ASCII : « é » y devient « e ». */
    static String ascii(String t) {
        return java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^ -~]", "?");
    }

    /** Un répertoire de balises EXIF ; les balises doivent y être triées. */
    private static final class Repertoire {
        final TreeMap<Integer, Valeur> balises = new TreeMap<>();
        final ByteOrder ordre;

        Repertoire(ByteOrder ordre) {
            this.ordre = ordre;
        }

        void texte(int balise, String t) {
            if (t == null) return;
            byte[] o = (ascii(t) + "\0").getBytes(StandardCharsets.US_ASCII);
            balises.put(balise, new Valeur(TEXTE, o.length, o));
        }

        void court(int balise, int v) {
            balises.put(balise, new Valeur(COURT, 1, ByteBuffer.allocate(2).order(ordre).putShort((short) v).array()));
        }

        void entier(int balise, int v) {
            balises.put(balise, new Valeur(LONG, 1, ByteBuffer.allocate(4).order(ordre).putInt(v).array()));
        }

        void octets(int balise, short type, int... v) {
            byte[] o = new byte[v.length];
            for (int k = 0; k < o.length; k++) o[k] = (byte) v[k];
            balises.put(balise, new Valeur(type, o.length, o));
        }

        void rationnels(int balise, long... v) {
            ByteBuffer b = ByteBuffer.allocate(4 * v.length).order(ordre);
            for (long x : v) b.putInt((int) x);
            balises.put(balise, new Valeur(RATIONNEL, v.length / 2, b.array()));
        }

        int taille() {
            return 6 + 12 * balises.size() + balises.values().stream().mapToInt(v -> v.octets.length > 4 ? v.octets.length + (v.octets.length & 1) : 0).sum();
        }

        /** @param place adresse à laquelle ces octets seront écrits */
        byte[] octets(long place) {
            ByteBuffer b = ByteBuffer.allocate(taille()).order(ordre);
            int libre = 6 + 12 * balises.size();
            b.putShort((short) balises.size());
            for (Map.Entry<Integer, Valeur> e : balises.entrySet()) {
                Valeur v = e.getValue();
                b.putShort((short) (int) e.getKey()).putShort(v.type).putInt(v.nombre);
                if (v.octets.length <= 4) b.put(java.util.Arrays.copyOf(v.octets, 4));
                else {
                    b.putInt((int) (place + libre));
                    b.put(libre, v.octets);
                    libre += v.octets.length + (v.octets.length & 1);
                }
            }
            b.putInt(0);
            return b.array();
        }
    }

    /** Remplit {@code principal} et renvoie les répertoires secondaires, à écrire à partir de {@code place}. */
    private byte[] completer(Repertoire principal, long place, String description) {
        ByteOrder ordre = principal.ordre;
        principal.texte(0x010E, description);
        principal.texte(0x010F, marque);
        principal.texte(0x0110, modele);
        principal.texte(0x0131, "PanoCreator");
        Repertoire exif = new Repertoire(ordre);
        if (pose != null) exif.rationnels(0x829A, pose.getNumerator(), pose.getDenominator());
        if (ouverture != null) exif.rationnels(0x829D, ouverture.getNumerator(), ouverture.getDenominator());
        if (iso != null && iso > 0 && iso < 65536) exif.court(0x8827, iso);
        exif.octets(0x9000, LIBRE, '0', '2', '3', '2');
        exif.texte(0x9003, date);
        exif.court(0xA001, 1);                       // sRVB
        exif.texte(0xA434, objectif);
        principal.entier(0x8769, (int) place);
        byte[] a = exif.octets(place), b = {};
        if (lieu != null) {
            Repertoire gps = new Repertoire(ordre);
            gps.octets(0, OCTET, 2, 3, 0, 0);
            gps.texte(1, lieu[0] < 0 ? "S" : "N");
            gps.rationnels(2, sexagesimal(lieu[0]));
            gps.texte(3, lieu[1] < 0 ? "W" : "E");
            gps.rationnels(4, sexagesimal(lieu[1]));
            if (!Double.isNaN(lieu[2])) {
                gps.octets(5, OCTET, lieu[2] < 0 ? 1 : 0);
                gps.rationnels(6, Math.round(Math.abs(lieu[2]) * 100), 100);
            }
            principal.entier(0x8825, (int) (place + a.length));
            b = gps.octets(place + a.length);
        }
        return ByteBuffer.allocate(a.length + b.length).put(a).put(b).array();
    }

    private static long[] sexagesimal(double degres) {
        long s = Math.round(Math.abs(degres) * 3600 * 10_000);
        return new long[]{s / 36_000_000, 1, s % 36_000_000 / 600_000, 1, s % 600_000, 10_000};
    }

    /** Bloc EXIF complet, sans l'en-tête propre au JPEG. */
    byte[] exif(String description) {
        ByteOrder ordre = ByteOrder.BIG_ENDIAN;
        Repertoire mesure = new Repertoire(ordre), principal = new Repertoire(ordre);
        completer(mesure, 0, description);
        int place = 8 + mesure.taille();                  // la taille ne dépend pas des adresses
        byte[] suite = completer(principal, place, description);
        return ByteBuffer.allocate(place + suite.length).order(ordre).put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8)
                .put(principal.octets(8)).put(suite).array();
    }

    /** Morceaux à insérer après l'en-tête d'un PNG : espace de couleurs et EXIF. */
    byte[] pourPng(String description) {
        byte[] exif = exif(description);
        ByteBuffer b = ByteBuffer.allocate(13 + 12 + exif.length);
        morceau(b, "sRGB", new byte[]{0});
        morceau(b, "eXIf", exif);
        return b.array();
    }

    private static void morceau(ByteBuffer b, String nom, byte[] contenu) {
        CRC32 crc = new CRC32();
        byte[] n = nom.getBytes(StandardCharsets.US_ASCII);
        crc.update(n);
        crc.update(contenu);
        b.putInt(contenu.length).put(n).put(contenu).putInt((int) crc.getValue());
    }

    /** Ajoute les informations à un TIFF déjà écrit : l'ancien répertoire est recopié, complété, à la fin du fichier. */
    void completerTiff(Path fichier, String description) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(fichier.toFile(), "rw")) {
            byte[] tete = new byte[8];
            f.readFully(tete);
            ByteOrder ordre = tete[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
            ByteBuffer t = ByteBuffer.wrap(tete).order(ordre);
            long fin = f.length() + (f.length() & 1);
            if (t.getShort(2) != 42 || fin > 0xFFFF_0000L) return;      // trop grand pour ces adresses : l'image reste intacte
            f.seek(t.getInt(4) & 0xFFFF_FFFFL);
            byte[] deux = new byte[2];
            f.readFully(deux);
            byte[] lignes = new byte[12 * (ByteBuffer.wrap(deux).order(ordre).getShort() & 0xFFFF)];
            f.readFully(lignes);
            ByteBuffer anciennes = ByteBuffer.wrap(lignes).order(ordre);
            Repertoire nouveau = new Repertoire(ordre);
            byte[] suite = completer(nouveau, fin, description);
            for (int p = 0; p < lignes.length; p += 12)
                // Les quatre derniers octets, valeur ou adresse, restent justes : le début du fichier ne bouge pas.
                nouveau.balises.put(anciennes.getShort(p) & 0xFFFF, new Valeur(anciennes.getShort(p + 2), anciennes.getInt(p + 4),
                        java.util.Arrays.copyOfRange(lignes, p + 8, p + 12)));
            long place = fin + suite.length + (suite.length & 1);
            f.seek(fin);
            f.write(suite);
            f.seek(place);
            f.write(nouveau.octets(place));
            f.seek(4);
            f.write(ByteBuffer.allocate(4).order(ordre).putInt((int) place).array());
        }
    }
}
