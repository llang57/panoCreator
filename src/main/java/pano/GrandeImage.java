package pano;

import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static pano.Langue.t;
import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

/**
 * Image finie trop grande pour tenir en mémoire : elle est calculée par bandes, de haut en bas, à mesure qu'on les demande.
 * Chaque bande est faite de morceaux assemblés avec assez de contexte pour que leurs bords ne se voient pas.
 */
abstract class GrandeImage implements AutoCloseable {

    /** Contexte nécessaire à la fusion autour d'un morceau. */
    private static final int MARGE = 160;
    /** La fusion travaille par réductions successives : des morceaux alignés sur cette grille sont réduits de la même façon. */
    private static final int GRILLE = 32;
    private static final int MORCEAU = 8192;
    /** Une bande de plus de 2 Go ne serait pas adressable. */
    private static final int LARGEUR_BANDES_HAUTES = 100_000;

    /** Partie de l'image entière à enregistrer. */
    final Fenetre place;
    /** Vrai pour 16 bits par couleur. */
    final boolean fin;
    /** Largeur des morceaux ; les tests en prennent de plus petits. */
    int cote = MORCEAU;
    private final Couleurs couleurs;
    private final Suivi suivi;

    /** @param suivi avance avec les bandes, de 0 à 1 */
    GrandeImage(Fenetre place, boolean fin, Couleurs couleurs, Suivi suivi) {
        this.place = place;
        this.fin = fin;
        this.couleurs = couleurs;
        this.suivi = suivi;
    }

    /** Largeur de l'image à enregistrer. */
    final int largeur() {
        return place.l();
    }

    /** Hauteur de l'image à enregistrer. */
    final int hauteur() {
        return place.h();
    }

    /** Nombre de lignes à demander à la fois ; un multiple de 512, côté des tuiles. */
    final int hauteurBande() {
        return largeur() > LARGEUR_BANDES_HAUTES ? 512 : 1024;
    }

    /** Calcule les lignes {@code y} à {@code y + h}, en BGR ; à libérer. */
    final Mat bande(int y, int h) throws IOException {
        Mat bande = new Mat(h, largeur(), fin ? CV_16UC3 : CV_8UC3);
        try {
            for (int x = 0; x < largeur(); x += cote) {
                int l = Math.min(cote, largeur() - x);
                suivi.etape(t("Calcul de l'image par morceaux…"), (y + (double) h * x / largeur()) / hauteur());
                Fenetre f = new Fenetre(place.largeur(), place.hauteur(), place.x() + x, place.y() + y, l, h);
                try (Mat morceau = morceau(f); Rect r = new Rect(x, 0, l, h); Mat ici = new Mat(bande, r)) {
                    couleurs.appliquer(morceau);
                    morceau.copyTo(ici);
                }
            }
            return bande;
        } catch (IOException | RuntimeException e) {
            bande.close();
            throw e;
        }
    }

    /** Calcule une partie de l'image entière. */
    abstract Mat morceau(Fenetre f) throws IOException;

    /** Libère les photos gardées en mémoire. */
    @Override
    public abstract void close();

    /** La même partie avec du contexte autour, sans sortir de l'image ; une sphère se referme sur elle-même. */
    static Fenetre avecContexte(Fenetre f, boolean sphere) {
        int x = Math.floorDiv(f.x() - MARGE, GRILLE) * GRILLE, y = Math.max(0, Math.floorDiv(f.y() - MARGE, GRILLE) * GRILLE);
        int x2 = f.x() + f.l() + MARGE, y2 = Math.min(f.hauteur(), f.y() + f.h() + MARGE);
        if (!sphere) {
            x = Math.max(0, x);
            x2 = Math.min(f.largeur(), x2);
        } else if (x2 - x >= f.largeur()) {
            x = 0;
            x2 = f.largeur();
        }
        return new Fenetre(f.largeur(), f.hauteur(), x, y, x2 - x, y2 - y);
    }

    /** Copie d'une partie d'un rendu qui la contient. */
    static Mat extraire(RenduSpherique.Resultat r, Fenetre f) {
        int x = r.place().tour() ? Math.floorMod(f.x(), f.largeur()) : f.x() - r.place().x(), y = f.y() - r.place().y();
        Mat sortie = new Mat(f.h(), f.l(), r.image().type());
        for (int fait = 0; fait < f.l(); ) {                  // la partie voulue peut passer d'un bord à l'autre
            int depart = (x + fait) % r.image().cols(), l = Math.min(f.l() - fait, r.image().cols() - depart);
            try (Rect de = new Rect(depart, y, l, f.h()); Rect vers = new Rect(fait, 0, l, f.h()); Mat a = new Mat(r.image(), de); Mat b = new Mat(sortie, vers)) {
                a.copyTo(b);
            }
            fait += l;
        }
        return sortie;
    }

    /**
     * Pose sur un rendu une image de la même vue, quelle que soit sa finesse, là où son masque est plein.
     *
     * @param dansLeVide seulement là où le rendu n'a rien
     */
    static void superposer(RenduSpherique.Resultat rendu, RenduSpherique.Resultat dessus, boolean dansLeVide) {
        Fenetre f = rendu.place(), d = dessus.place();
        float[] colonnes = new float[f.l()], lignes = new float[f.h()];
        int[] x = {f.l(), -1}, y = {f.h(), -1};
        for (int i = 0; i < f.l(); i++) {
            colonnes[i] = (float) d.colonne((f.x() + i + 0.5) * d.largeur() / f.largeur() - 0.5);
            if (colonnes[i] > -0.5 && colonnes[i] < d.l() - 0.5) {
                x[0] = Math.min(x[0], i);
                x[1] = i;
            }
        }
        for (int j = 0; j < f.h(); j++) {
            lignes[j] = (float) ((f.y() + j + 0.5) * d.hauteur() / f.hauteur() - 0.5 - d.y());
            if (lignes[j] > -0.5 && lignes[j] < d.h() - 0.5) {
                y[0] = Math.min(y[0], j);
                y[1] = j;
            }
        }
        if (x[1] < 0 || y[1] < 0) return;
        int l = x[1] + 1 - x[0], h = y[1] + 1 - y[0];
        try (PointerScope memoire = new PointerScope()) {
            Rect zone = new Rect(x[0], y[0], l, h);
            Mat ligne = new Mat(1, l, CV_32F), colonne = new Mat(h, 1, CV_32F), mx = new Mat(), my = new Mat(), masque = new Mat(), image = new Mat();
            ligne.<FloatBuffer>createBuffer().put(colonnes, x[0], l);
            colonne.<FloatBuffer>createBuffer().put(lignes, y[0], h);
            repeat(ligne, h, 1, mx);
            repeat(colonne, 1, l, my);
            remap(dessus.masque(), masque, mx, my, INTER_NEAREST, BORDER_CONSTANT, Scalar.BLACK);
            Mat present = new Mat(rendu.masque(), zone);
            if (dansLeVide) {
                Mat vide = new Mat();
                bitwise_not(present, vide);
                bitwise_and(masque, vide, masque);
            }
            if (countNonZero(masque) == 0) return;
            remap(dessus.image(), image, mx, my, INTER_LINEAR, BORDER_REPLICATE, Scalar.BLACK);
            if (image.depth() != rendu.image().depth())
                image.convertTo(image, rendu.image().depth(), rendu.image().depth() == CV_16U ? 257 : 1 / 257.0, 0);
            image.copyTo(new Mat(rendu.image(), zone), masque);
            present.setTo(new Mat(1, 1, CV_8U, Scalar.WHITE), masque);
        }
    }

    /** Ce qui, dans l'aperçu, a été inventé pour combler les fentes : les morceaux le reprennent tel quel. Null s'il n'y a rien. */
    static RenduSpherique.Resultat combler(RenduSpherique.Resultat apercu) {
        Mat avant = apercu.masque().clone(), comble = new Mat();
        try (avant; PointerScope memoire = new PointerScope()) {
            if (Bouchage.boucher(apercu.image(), apercu.masque(), apercu.place().tour()) == 0) {
                apercu.close();
                return null;
            }
            absdiff(apercu.masque(), avant, comble);
            // Le bord des photos n'est pas tout à fait au même endroit sur l'aperçu, plus grossier.
            dilate(comble, comble, getStructuringElement(MORPH_RECT, new org.bytedeco.opencv.opencv_core.Size(5, 5)));
        }
        apercu.masque().close();
        return new RenduSpherique.Resultat(apercu.image(), comble, apercu.couverture(), 0, apercu.place());
    }

    /** Garde en mémoire les dernières photos lues : chacune sert à plusieurs bandes de suite. */
    static final class Reserve implements RenduSpherique.Source, AutoCloseable {
        private final RenduSpherique.Source source;
        private final long limite;
        private final Map<Integer, Mat> photos = new LinkedHashMap<>(16, 0.75f, true);
        private long octets;

        /** @param limite en octets */
        Reserve(RenduSpherique.Source source, long limite) {
            this.source = source;
            this.limite = limite;
        }

        @Override
        public Mat photo(int i) throws IOException {
            Mat deja = photos.get(i);
            if (deja != null) return deja;
            Mat lue = source.photo(i);
            lue.retainReference();                        // survit à la portée de l'appelant
            photos.put(i, lue);
            octets += lue.total() * lue.elemSize();
            for (Iterator<Mat> p = photos.values().iterator(); octets > limite && photos.size() > 1; ) {
                Mat ancienne = p.next();
                octets -= ancienne.total() * ancienne.elemSize();
                p.remove();
                ancienne.releaseReference();
            }
            return lue;
        }

        @Override
        public void close() {
            photos.values().forEach(Mat::releaseReference);
            photos.clear();
        }
    }

    // ---- Panorama et photo 360° ----

    private static final int PIXELS_RETOUCHE = 60_000_000;

    /** Panorama ou photo 360°, d'après le calage de l'aperçu. */
    static final class Spherique extends GrandeImage {
        private final Assemblage.Sphere sphere;
        private final SphereStitcher moteur;
        private final int largeur;
        private final int[][] tailles;
        private final Reserve photos;
        private final Mat sol;
        private final RenduSpherique.Resultat comble;
        private final List<RenduSpherique.Resultat> retouches = new ArrayList<>();

        /**
         * @param largeur de la sphère entière
         * @param tailles largeur et hauteur en pleine taille de chaque photo
         * @param sol     image retouchée du nadir, qui sera libérée ; null sans retouche
         * @param apercu  petit rendu dont les fentes ne sont pas encore comblées ; il sera libéré
         */
        Spherique(Assemblage.Sphere sphere, SphereStitcher moteur, RenduSpherique.Source source, int[][] tailles, long memoire, int largeur,
                  Fenetre place, Mat sol, RenduSpherique.Resultat apercu, boolean fin, Couleurs couleurs, Suivi suivi) throws IOException {
            super(place, fin, couleurs, suivi);
            this.sphere = sphere;
            this.moteur = moteur;
            this.largeur = largeur;
            this.tailles = SphereStitcher.utiles(sphere.calage(), tailles, largeur);
            this.photos = new Reserve(sphere.calage().source(source, this.tailles), memoire);
            this.sol = sol;
            this.comble = combler(apercu);
            for (Tampon t : sphere.tampons()) if (t.deplacement() != null) retoucher(t);
        }

        /** Calcule d'avance l'endroit recouvert : la copie peut venir de très loin. */
        private void retoucher(Tampon t) throws IOException {
            int l = largeur;
            Fenetre[] f = t.places(sphere.cadrage(), l);
            double pixels = Math.max((double) f[0].l() * f[0].h(), (double) f[1].l() * f[1].h());
            // Près des pôles, l'image est très étirée : la réduire un peu ne s'y voit pas.
            if (pixels > PIXELS_RETOUCHE) f = t.places(sphere.cadrage(), l = (int) (l * Math.sqrt(PIXELS_RETOUCHE / pixels)) / 64 * 64);
            try (var dessous = complet(f[0]); var origine = complet(f[1])) {
                Mat touches = new Mat(dessous.masque().size(), CV_8U, Scalar.BLACK);
                t.poser(dessous, origine, sphere.cadrage(), touches);
                retouches.add(new RenduSpherique.Resultat(dessous.image().clone(), touches, 0, 0, dessous.place()));
            }
        }

        /** Rendu de la partie de sphère {@code f} et de son contexte, retouches comprises. */
        private RenduSpherique.Resultat complet(Fenetre f) throws IOException {
            var rendu = moteur.morceau(photos, tailles, sphere.calage(), avecContexte(f, true), fin);
            if (comble != null) superposer(rendu, comble, true);
            if (sol != null) rendu = sphere.retouche().poser(rendu, sphere.cadrage(), sol);
            for (var r : retouches) superposer(rendu, r, false);
            return rendu;
        }

        @Override
        Mat morceau(Fenetre f) throws IOException {
            MiseAPlat projection = sphere.projection();
            if (projection.directe()) try (var rendu = complet(f)) {
                return extraire(rendu, f);
            }
            try (var rendu = complet(projection.source(f, largeur)); var plat = projection.convertir(rendu, f)) {
                return plat.image().clone();
            }
        }

        @Override
        public void close() {
            photos.close();
            if (sol != null) sol.close();
            if (comble != null) comble.close();
            retouches.forEach(RenduSpherique.Resultat::close);
        }
    }

    // ---- Image déjà faite ----

    /** Image qui a pu être calculée d'un coup, donnée par bandes comme les autres. */
    static final class EnMemoire extends GrandeImage {
        private final Mat image;

        /** @param image sera libérée */
        EnMemoire(Mat image, Suivi suivi) {
            super(Fenetre.entiere(image.cols(), image.rows()), image.depth() == CV_16U, Couleurs.NEUTRE, suivi);
            this.image = image;
        }

        @Override
        Mat morceau(Fenetre f) {
            try (Rect r = new Rect(f.x(), f.y(), f.l(), f.h()); Mat partie = new Mat(image, r)) {
                return partie.clone();
            }
        }

        @Override
        public void close() {
            image.close();
        }
    }

    // ---- Surface plate ----

    /** Surface plate, d'après le calage de l'aperçu. */
    static final class Plate extends GrandeImage {
        private final MosaiquePlate.Calage calage;
        private final int[][] tailles;
        private final Reserve photos;
        private final RenduSpherique.Resultat comble;

        /** Mêmes paramètres que pour un panorama. */
        Plate(MosaiquePlate.Calage calage, RenduSpherique.Source source, int[][] tailles, long memoire, Fenetre place,
              RenduSpherique.Resultat apercu, boolean fin, Couleurs couleurs, Suivi suivi) {
            super(place, fin, couleurs, suivi);
            this.calage = calage;
            this.tailles = tailles;
            this.photos = new Reserve(source, memoire);
            this.comble = combler(apercu);
        }

        @Override
        Mat morceau(Fenetre f) throws IOException {
            try (var rendu = MosaiquePlate.assembler(calage, photos, tailles, avecContexte(f, false), fin, (m, k) -> { })) {
                if (comble != null) superposer(rendu, comble, true);
                return extraire(rendu, f);
            }
        }

        @Override
        public void close() {
            photos.close();
            if (comble != null) comble.close();
        }
    }
}
