package pano;

import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.ShortPointer;
import org.bytedeco.opencv.opencv_core.Mat;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.SampleModel;
import java.awt.image.WritableRaster;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Vector;
import java.util.stream.IntStream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import static pano.Langue.t;

/** Écrit une {@link GrandeImage} dans un fichier à mesure qu'elle est calculée, sans jamais l'avoir entière en mémoire. */
final class Ecrivain {

    /** Plus grand côté d'un JPEG. */
    static final int COTE_JPEG = 65_500;
    /** Plus grand nombre de pixels que Java accepte de décrire. */
    static final double PIXELS_JPEG = 2_100_000_000.0;
    private static final int TUILE = 512;

    private Ecrivain() {
    }

    // ---- TIFF ----

    /**
     * TIFF découpé en tuiles, que les logiciels ouvrent sans tout lire. Au-delà de 4 Go, il devient un BigTIFF : ses adresses
     * sont deux fois plus longues.
     *
     * @param big impose le BigTIFF
     */
    static void tiff(GrandeImage image, Enregistrement.Compression compression, Prise prise, String description, Path fichier, boolean big) throws IOException {
        int l = image.largeur(), h = image.hauteur(), colonnes = (l + TUILE - 1) / TUILE, octets = image.fin ? 2 : 1;
        int nombre = colonnes * ((h + TUILE - 1) / TUILE);
        boolean compresse = compression != Enregistrement.Compression.AUCUNE;
        boolean grand = big || (double) colonnes * TUILE * (h + TUILE) * 3 * octets > 4.0e9;
        long[] adresses = new long[nombre], longueurs = new long[nombre];
        try (FileChannel sortie = FileChannel.open(fichier, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ecrire(sortie, ByteBuffer.allocate(16));                          // l'en-tête, connu à la fin
            for (int y = 0; y < h; y += image.hauteurBande()) {
                int lignes = Math.min(image.hauteurBande(), h - y), rangees = (lignes + TUILE - 1) / TUILE, premiere = y / TUILE * colonnes;
                try (Mat bande = image.bande(y, lignes)) {
                    for (int r = 0; r < rangees; r++) {
                        int rangee = r;
                        List<byte[]> tuiles = IntStream.range(0, colonnes).parallel()
                                .mapToObj(c -> tuile(bande, c * TUILE, rangee * TUILE, compresse, compression == Enregistrement.Compression.FORTE ? 9 : 2)).toList();
                        for (int c = 0; c < colonnes; c++) {
                            adresses[premiere + r * colonnes + c] = sortie.position();
                            longueurs[premiere + r * colonnes + c] = tuiles.get(c).length;
                            ecrire(sortie, ByteBuffer.wrap(tuiles.get(c)));
                            if ((sortie.position() & 1) == 1) ecrire(sortie, ByteBuffer.allocate(1));
                        }
                    }
                }
            }
            Balises b = new Balises(grand);
            b.nombres(256, 4, l);
            b.nombres(257, 4, h);
            b.nombres(258, 3, 8 * octets, 8 * octets, 8 * octets);
            b.nombres(259, 3, compresse ? 8 : 1);
            b.nombres(262, 3, 2);
            b.texte(270, description);
            b.nombres(277, 3, 3);
            b.nombres(284, 3, 1);
            if (compresse) b.nombres(317, 3, 2);
            b.nombres(322, 3, TUILE);
            b.nombres(323, 3, TUILE);
            b.nombres(324, grand ? 16 : 4, adresses);
            b.nombres(325, 4, longueurs);
            b.texte(271, prise.marque());
            b.texte(272, prise.modele());
            b.texte(305, "PanoCreator");
            b.texte(306, prise.date());
            long place = sortie.position();
            ecrire(sortie, b.octets(place));
            ByteBuffer tete = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).put((byte) 'I').put((byte) 'I');
            if (grand) tete.putShort((short) 43).putShort((short) 8).putShort((short) 0).putLong(place);
            else tete.putShort((short) 42).putInt((int) place);
            sortie.position(0);
            ecrire(sortie, tete.rewind());
        }
        if (!grand) prise.completerTiff(fichier, description);
    }

    private static void ecrire(FileChannel sortie, ByteBuffer octets) throws IOException {
        while (octets.hasRemaining()) sortie.write(octets);
    }

    /** Une tuile, complétée par du noir au bord de l'image ; chaque valeur y est remplacée par l'écart avec sa voisine de gauche. */
    private static byte[] tuile(Mat bande, int x, int y, boolean compresse, int effort) {
        int l = Math.min(TUILE, bande.cols() - x), h = Math.min(TUILE, bande.rows() - y), octets = (int) bande.elemSize1();
        byte[] v = new byte[TUILE * TUILE * 3 * octets];
        int[] ligne = new int[3 * TUILE];
        for (int j = 0; j < h; j++) {
            java.util.Arrays.fill(ligne, 0);
            lire(bande, x, y + j, l, ligne);
            int p = j * TUILE * 3 * octets;
            for (int k = 0; k < ligne.length; k++) {
                int e = compresse && k >= 3 ? ligne[k] - ligne[k - 3] : ligne[k];
                v[p++] = (byte) e;
                if (octets == 2) v[p++] = (byte) (e >> 8);
            }
        }
        return compresse ? comprimer(v, effort) : v;
    }

    /** Pixels d'un bout de ligne, dans l'ordre rouge, vert, bleu. */
    private static void lire(Mat image, int x, int y, int l, int[] rvb) {
        try (BytePointer p = image.ptr(y, x)) {
            if (image.elemSize1() == 1) {
                byte[] v = new byte[3 * l];
                p.get(v);
                for (int k = 0; k < v.length; k++) rvb[k] = v[k - k % 3 + 2 - k % 3] & 0xFF;
            } else try (ShortPointer mots = new ShortPointer(p)) {
                short[] v = new short[3 * l];
                mots.get(v);
                for (int k = 0; k < v.length; k++) rvb[k] = v[k - k % 3 + 2 - k % 3] & 0xFFFF;
            }
        }
    }

    private static byte[] comprimer(byte[] v, int effort) {
        Deflater d = new Deflater(effort);
        try {
            d.setInput(v);
            d.finish();
            ByteArrayOutputStream sortie = new ByteArrayOutputStream(v.length / 2);
            byte[] tampon = new byte[1 << 16];
            while (!d.finished()) sortie.write(tampon, 0, d.deflate(tampon));
            return sortie.toByteArray();
        } finally {
            d.end();
        }
    }

    /** Répertoire d'un TIFF, aux adresses de 4 ou de 8 octets. */
    private static final class Balises {
        private record Valeur(int type, long nombre, byte[] octets) {
        }

        private final Map<Integer, Valeur> valeurs = new TreeMap<>();
        private final boolean grand;

        Balises(boolean grand) {
            this.grand = grand;
        }

        /** @param type 3 pour 2 octets, 4 pour 4 octets, 16 pour 8 octets */
        void nombres(int balise, int type, long... v) {
            ByteBuffer b = ByteBuffer.allocate(v.length * (type == 3 ? 2 : type == 4 ? 4 : 8)).order(ByteOrder.LITTLE_ENDIAN);
            for (long x : v) {
                if (type == 3) b.putShort((short) x);
                else if (type == 4) b.putInt((int) x);
                else b.putLong(x);
            }
            valeurs.put(balise, new Valeur(type, v.length, b.array()));
        }

        void texte(int balise, String t) {
            if (t == null) return;
            byte[] o = (Prise.ascii(t) + "\0").getBytes(StandardCharsets.US_ASCII);
            valeurs.put(balise, new Valeur(2, o.length, o));
        }

        /** @param place adresse à laquelle ces octets seront écrits */
        ByteBuffer octets(long place) {
            int mot = grand ? 8 : 4, tete = grand ? 8 + 20 * valeurs.size() + 8 : 2 + 12 * valeurs.size() + 4;
            int total = tete + valeurs.values().stream().mapToInt(v -> v.octets.length > mot ? v.octets.length + 7 & ~7 : 0).sum();
            ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
            int libre = tete;
            if (grand) b.putLong(valeurs.size());
            else b.putShort((short) valeurs.size());
            for (var e : valeurs.entrySet()) {
                Valeur v = e.getValue();
                b.putShort((short) (int) e.getKey()).putShort((short) v.type);
                if (grand) b.putLong(v.nombre);
                else b.putInt((int) v.nombre);
                if (v.octets.length <= mot) b.put(java.util.Arrays.copyOf(v.octets, mot));
                else {
                    if (grand) b.putLong(place + libre);
                    else b.putInt((int) (place + libre));
                    b.put(libre, v.octets);
                    libre += v.octets.length + 7 & ~7;
                }
            }
            return b.rewind();
        }
    }

    // ---- PNG ----

    /** PNG écrit bande par bande. */
    static void png(GrandeImage image, Enregistrement.Compression compression, Prise prise, String description, Path fichier) throws IOException {
        int l = image.largeur(), h = image.hauteur(), octets = image.fin ? 2 : 1, ligne = 1 + 3 * octets * l;
        Deflater d = new Deflater(compression == Enregistrement.Compression.AUCUNE ? 0 : compression == Enregistrement.Compression.NORMALE ? 3 : 9);
        try (DataOutputStream sortie = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(fichier), 1 << 20))) {
            sortie.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
            morceau(sortie, "IHDR", ByteBuffer.allocate(13).putInt(l).putInt(h).put((byte) (8 * octets)).put((byte) 2).put(new byte[3]).array(), 13);
            sortie.write(prise.pourPng(description));
            byte[] tampon = new byte[1 << 20];
            for (int y = 0; y < h; y += image.hauteurBande()) {
                int lignes = Math.min(image.hauteurBande(), h - y);
                try (Mat bande = image.bande(y, lignes)) {
                    int paquet = 64;
                    for (int debut = 0; debut < lignes; debut += paquet) {
                        int premiere = debut;
                        for (byte[] filtree : IntStream.range(0, Math.min(paquet, lignes - debut)).parallel().mapToObj(j -> filtrer(bande, premiere + j, ligne, octets)).toList()) {
                            d.setInput(filtree);
                            while (!d.needsInput()) vider(d, tampon, sortie);
                        }
                    }
                }
            }
            d.finish();
            while (!d.finished()) vider(d, tampon, sortie);
            morceau(sortie, "IEND", new byte[0], 0);
        } finally {
            d.end();
        }
    }

    private static void vider(Deflater d, byte[] tampon, DataOutputStream sortie) throws IOException {
        int n = d.deflate(tampon);
        if (n > 0) morceau(sortie, "IDAT", tampon, n);
    }

    /** Ligne précédée de son filtre : chaque valeur est remplacée par l'écart avec sa voisine de gauche. */
    private static byte[] filtrer(Mat bande, int y, int longueur, int octets) {
        int[] rvb = new int[3 * bande.cols()];
        lire(bande, 0, y, bande.cols(), rvb);
        byte[] v = new byte[longueur];
        v[0] = 1;
        for (int k = 0, p = 1; k < rvb.length; k++) {
            int avant = k < 3 ? 0 : rvb[k - 3];
            if (octets == 2) v[p++] = (byte) ((rvb[k] >> 8) - (avant >> 8));
            v[p++] = (byte) (rvb[k] - avant);
        }
        return v;
    }

    private static void morceau(DataOutputStream sortie, String nom, byte[] contenu, int longueur) throws IOException {
        CRC32 crc = new CRC32();
        byte[] n = nom.getBytes(StandardCharsets.US_ASCII);
        crc.update(n);
        crc.update(contenu, 0, longueur);
        sortie.writeInt(longueur);
        sortie.write(n);
        sortie.write(contenu, 0, longueur);
        sortie.writeInt((int) crc.getValue());
    }

    // ---- JPEG ----

    /** @param segments informations à placer en tête du fichier */
    static void jpeg(GrandeImage image, int qualite, List<byte[]> segments, Path fichier) throws IOException {
        ImageWriter encodeur = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (OutputStream sortie = new Enveloppe(new BufferedOutputStream(Files.newOutputStream(fichier), 1 << 20), segments);
             ImageOutputStream flux = new javax.imageio.stream.MemoryCacheImageOutputStream(sortie); Lignes lignes = new Lignes(image)) {
            ImageWriteParam p = encodeur.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(qualite / 100f);
            encodeur.setOutput(flux);
            encodeur.write(null, new IIOImage(lignes, null, null), p);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            encodeur.dispose();
        }
    }

    /** Insère les informations après l'en-tête que l'encodeur écrit en premier. */
    private static final class Enveloppe extends OutputStream {
        private final OutputStream sortie;
        private final List<byte[]> segments;
        private ByteArrayOutputStream tete = new ByteArrayOutputStream();

        Enveloppe(OutputStream sortie, List<byte[]> segments) {
            this.sortie = sortie;
            this.segments = segments;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int debut, int longueur) throws IOException {
            if (tete == null) {
                sortie.write(b, debut, longueur);
                return;
            }
            tete.write(b, debut, longueur);
            byte[] v = tete.toByteArray();
            int fin = v.length < 6 ? Integer.MAX_VALUE : ImageService.finEnTete(v);
            if (v.length < fin) return;
            sortie.write(v, 0, fin);
            for (byte[] s : segments) {
                sortie.write(ByteBuffer.allocate(4).putShort((short) 0xFFE1).putShort((short) (s.length + 2)).array());
                sortie.write(s);
            }
            sortie.write(v, fin, v.length - fin);
            tete = null;
        }

        @Override
        public void close() throws IOException {
            sortie.close();
        }
    }

    /**
     * Fait passer une {@link GrandeImage} pour une image Java d'une seule pièce. L'encodeur ne la lit qu'une ligne après
     * l'autre : seule la bande en cours existe.
     */
    private static final class Lignes implements RenderedImage, AutoCloseable {
        private final GrandeImage image;
        private final SampleModel forme;
        private final ColorModel couleurs = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        private Mat bande;
        private int debut = -1;

        Lignes(GrandeImage image) {
            this.image = image;
            // Une seule ligne : Java refuse de décrire une image de plus de 2 Go, même s'il ne la garde jamais en entier.
            forme = new PixelInterleavedSampleModel(DataBuffer.TYPE_BYTE, image.largeur(), 1, 3, 3 * image.largeur(), new int[]{0, 1, 2});
        }

        /** Une ligne de l'image, seule. */
        private Raster ligne(int x, int y, int l) {
            int hauteur = image.hauteurBande(), voulue = y / hauteur * hauteur;
            if (voulue != debut) try {
                close();
                bande = image.bande(voulue, Math.min(hauteur, image.hauteur() - voulue));
                debut = voulue;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            int[] rvb = new int[3 * l];
            lire(bande, x, y - debut, l, rvb);
            byte[] v = new byte[rvb.length];
            for (int k = 0; k < v.length; k++) v[k] = (byte) rvb[k];
            return Raster.createInterleavedRaster(new DataBufferByte(v, v.length), l, 1, 3 * l, 3, new int[]{0, 1, 2}, null);
        }

        @Override
        public void close() {
            if (bande != null) bande.close();
            bande = null;
        }

        private final class Tout extends Raster {
            Tout() {
                super(forme, new DataBuffer(DataBuffer.TYPE_BYTE, 0) {
                    @Override
                    public int getElem(int banque, int i) {
                        throw new UnsupportedOperationException();
                    }

                    @Override
                    public void setElem(int banque, int i, int v) {
                        throw new UnsupportedOperationException();
                    }
                }, new Rectangle(0, 0, image.largeur(), image.hauteur()), new Point(0, 0), null);
            }

            @Override
            public Raster createChild(int x, int y, int l, int h, int x0, int y0, int[] canaux) {
                if (h != 1) throw new UnsupportedOperationException();
                return ligne(x, y, l).createTranslatedChild(x0, y0);
            }
        }

        @Override
        public Raster getTile(int x, int y) {
            return new Tout();
        }

        @Override
        public Raster getData() {
            return new Tout();
        }

        @Override
        public Raster getData(Rectangle r) {
            return new Tout();
        }

        @Override
        public WritableRaster copyData(WritableRaster r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Vector<RenderedImage> getSources() {
            return null;
        }

        @Override
        public Object getProperty(String nom) {
            return java.awt.Image.UndefinedProperty;
        }

        @Override
        public String[] getPropertyNames() {
            return null;
        }

        @Override
        public ColorModel getColorModel() {
            return couleurs;
        }

        @Override
        public SampleModel getSampleModel() {
            return forme;
        }

        @Override
        public int getWidth() {
            return image.largeur();
        }

        @Override
        public int getHeight() {
            return image.hauteur();
        }

        @Override
        public int getMinX() {
            return 0;
        }

        @Override
        public int getMinY() {
            return 0;
        }

        @Override
        public int getNumXTiles() {
            return 1;
        }

        @Override
        public int getNumYTiles() {
            return 1;
        }

        @Override
        public int getMinTileX() {
            return 0;
        }

        @Override
        public int getMinTileY() {
            return 0;
        }

        @Override
        public int getTileWidth() {
            return image.largeur();
        }

        @Override
        public int getTileHeight() {
            return image.hauteur();
        }

        @Override
        public int getTileGridXOffset() {
            return 0;
        }

        @Override
        public int getTileGridYOffset() {
            return 0;
        }
    }
}
