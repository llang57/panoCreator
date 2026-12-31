package pano;

import static pano.Langue.t;

import javafx.scene.image.Image;
import org.bytedeco.javacpp.PointerScope;
import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Des photos et des choix de l'utilisateur à l'image : choisit le moteur, calcule l'aperçu, écrit le fichier.
 * Ne connaît pas la fenêtre. À appeler depuis un seul thread, à grande pile : voir {@code MainController.PILE}.
 */
class Assemblage {

    private static final int LARGEUR_APERCU = 4096;
    /** Le Stitcher garde toutes les photos en mémoire à la fois : au-delà, le moteur maison s'en charge. */
    private static final long PIXELS_STITCHER = 400_000_000;
    private static final int COTE_AFFICHE = 2400;
    /** Ajouté au message quand un masque ne peut pas être suivi partout ; la fenêtre des masques le reprend. */
    static final String RESTE = "Une partie de ce que vous effacez n'est visible sur aucune autre photo : elle reste dans l'image.";

    /** Tout ce qu'il faut pour calculer une image, sans dépendre de ce que l'utilisateur change ensuite. */
    record Demande(Projet projet, List<Photo> photos, boolean carteGraphique) {

        /** Une photo écartée par l'utilisateur n'existe pas pour le calcul. */
        Demande {
            photos = photos.stream().filter(p -> !projet.exclues().contains(p.id())).toList();
        }

        /** Points à la main dont les deux photos servent, dans l'ordre des écarts du calage. */
        List<PointControle> points() {
            return presents(projet.points());
        }

        private List<PointControle> presents(List<PointControle> points) {
            Set<String> ids = photos.stream().map(Photo::id).collect(Collectors.toSet());
            return points.stream().filter(p -> ids.contains(p.photoA()) && ids.contains(p.photoB())).toList();
        }

        /** Points ajoutés à la main, avec le rang de leurs photos. */
        List<AlignementSpherique.Manuel> manuels() {
            return enIndices(points());
        }

        /** Points supprimés par l'utilisateur, avec le rang de leurs photos. */
        List<AlignementSpherique.Manuel> ecartes() {
            return enIndices(presents(projet.ecartes()));
        }

        private List<AlignementSpherique.Manuel> enIndices(List<PointControle> points) {
            Map<String, Integer> rangs = new HashMap<>();
            for (int i = 0; i < photos.size(); i++) rangs.put(photos.get(i).id(), i);
            return points.stream().map(c -> new AlignementSpherique.Manuel(rangs.get(c.photoA()), rangs.get(c.photoB()),
                    new double[]{c.ua(), c.va(), c.ub(), c.vb()})).toList();
        }

        /** Une position donnée à la main passe avant celle d'un autre projet. */
        Map<Integer, double[]> gabarit() {
            Map<Integer, double[]> parIndice = new HashMap<>();
            for (int i = 0; i < photos.size(); i++) {
                String id = photos.get(i).id();
                if (projet.gabarit().containsKey(id) && !projet.positions().containsKey(id)) parIndice.put(i, projet.gabarit().get(id));
            }
            return parIndice;
        }

        /** Rang de prise de vue des photos : une photo écartée laisse sa place vide dans la grille. */
        Grille.Serie serie() {
            List<String> ids = projet.photos().stream().map(Projet.Reference::id).toList();
            return new Grille.Serie(projet.grille(), photos.stream().mapToInt(p -> ids.indexOf(p.id())).toArray(), ids.size(), positions().keySet());
        }

        /** Placements faits à la main, par rang de photo. */
        Map<Integer, Position> positions() {
            Map<Integer, Position> parIndice = new HashMap<>();
            for (int i = 0; i < photos.size(); i++) {
                Position p = projet.positions().get(photos.get(i).id());
                if (p != null) parIndice.put(i, p);
            }
            return parIndice;
        }

        /** Projection avec le réglage choisi dans le projet, sinon son réglage de départ. */
        MiseAPlat regler(ProjectionSortie type) {
            return new MiseAPlat(type, projet.reglages().getOrDefault(type, type.depart));
        }
    }

    /**
     * @param fine    la même image en plus grand, pour le zoom ; null si {@code image} a déjà tous les détails
     * @param cadre   partie affichée du panorama entier : gauche, haut, largeur, hauteur, de 0 à 1
     * @param pleine  taille approximative de l'image enregistrée, en pixels
     * @param detail  la même quand on garde tous les détails des photos, sans se limiter à la mémoire de l'ordinateur
     * @param etendue largeur de la vue qui contiendrait toutes les photos, en degrés
     * @param pivot   pour tourner l'aperçu à la souris ; null si le Stitcher l'a fait
     * @param plat    calage d'une surface plate ; null pour un panorama
     */
    record Apercu(Image image, Image fine, Set<Integer> utilisees, Sphere sphere, double[] cadre, int[] pleine, double etendue, String message, Pivot pivot,
                  MosaiquePlate.Calage plat, int[] detail) {
        /** Panorama du Stitcher, qui garde toujours tous les détails. */
        Apercu(Image image, Image fine, Set<Integer> utilisees, int[] pleine, String message) {
            this(image, fine, utilisees, null, null, pleine, 360, message, null, null, pleine);
        }
    }

    /**
     * Calage du moteur sphérique pour l'aperçu affiché, réutilisé à l'export.
     *
     * @param base   calage automatique
     * @param calage le même, tourné selon {@code cadrage}
     * @param simple panorama partiel à découper, et non photo 360°
     * @param retouche du sol, dans le repère de {@code base} ; null s'il n'y en a pas
     * @param tampons  défauts recouverts, dans le même repère
     */
    record Sphere(List<Photo> photos, SphereStitcher.Calage base, SphereStitcher.Calage calage, Cadrage cadrage,
                          MiseAPlat projection, List<PointControle> points, boolean simple, boolean recadrer, Retouche retouche, List<Tampon> tampons) {

        /** Déduit le calage orienté du calage de base et du cadrage. */
        Sphere(List<Photo> photos, SphereStitcher.Calage base, Cadrage cadrage, MiseAPlat projection,
               List<PointControle> points, boolean simple, boolean recadrer, Retouche retouche, List<Tampon> tampons) {
            this(photos, base, cadrage == Cadrage.NEUTRE ? base : SphereStitcher.orienter(base, cadrage.rotation()),
                    cadrage, projection, points, simple, recadrer, retouche, tampons);
        }

        /** Même sphère, dans une autre projection. */
        Sphere avec(MiseAPlat autre) {
            return new Sphere(photos, base, calage, cadrage, autre, points, simple, recadrer, retouche, tampons);
        }

        /** Même sphère, avec d'autres défauts recouverts. */
        Sphere avec(List<Tampon> autres) {
            return new Sphere(photos, base, calage, cadrage, projection, points, simple, recadrer, retouche, autres);
        }

        /** Pose la retouche du sol, que {@code image} fournit à la bonne taille, puis recouvre les défauts ; null sans retouche. */
        RenduSpherique.Resultat retoucher(RenduSpherique.Resultat rendu, Mat image) {
            var pose = image == null ? rendu : retouche.poser(rendu, cadrage, image);
            Tampon.poser(pose, cadrage, tampons);
            return pose;
        }

        /** Vrai si une image retouchée du sol est à poser. */
        boolean retouchee() {
            return !simple && retouche != null && retouche.posee();
        }

        /** Image retouchée du sol, en petit pour l'aperçu ; null sans retouche. */
        Mat solReduit() {
            return retouchee() ? retouche.reduite() : null;
        }

        /** Partie de la sphère à calculer. */
        Fenetre.Zone zone() {
            return SphereStitcher.zone(calage, cadrage, simple);
        }

        /** Partie à garder du rendu une fois projeté. */
        Rect cadre(RenduSpherique.Resultat projete) {
            return simple ? SphereStitcher.cadre(projete, recadrer, cadrage)
                    : new Rect(0, 0, projete.image().cols(), projete.image().rows());
        }
    }

    private final ImageService images;
    private final PanoramaStitcher assembleur;
    private final SphereStitcher spherique = new SphereStitcher();

    Assemblage(ImageService images, PanoramaStitcher assembleur) {
        this.images = images;
        this.assembleur = assembleur;
    }

    /** Calcule l'aperçu d'une demande, en reconnaissant au besoin le type d'image. À appeler hors du fil de l'interface. */
    Apercu calculer(Demande d, Suivi suivi) throws StitchException, IOException {
        CarteGraphique.activer(d.carteGraphique);
        Projet p = d.projet;
        List<IndiceObjectif> indices = indices(d.photos, p.objectifs());
        if (p.type() == MainView.Type.PLAT) return apercuPlat(d, calerPlat(d, suivi), suivi);
        if (p.type() == MainView.Type.SPHERE || p.type() == MainView.Type.AUTO && !d.positions().isEmpty()) return apercuSpherique(d, indices, suivi);
        AlignementSpherique.Resultat essai = p.type() == MainView.Type.AUTO ? essayer(d, indices, suivi) : null;
        if (essai != null && SphereStitcher.couvreSphere(essai, d.photos.stream().map(Photo::reduite).toList())) return apercuSpherique(d, indices, suivi);
        boolean oriente = p.orientable() || p.cadrage() != Cadrage.NEUTRE || !d.regler(p.projectionPanorama()).directe()
                || !masques(p.masques(), d.photos).isEmpty() || !p.tampons().isEmpty() || !d.points().isEmpty() || !d.ecartes().isEmpty();
        String conseil = "";
        if (essai != null && !oriente) {
            var plat = calerPlat(d, suivi);
            if (nettementPlat(plat, essai)) return apercuPlat(d, plat, suivi);
            // Vues de si loin et sans EXIF pour trancher, les deux hypothèses se valent.
            if (plat != null && plat.utilisees().size() == d.photos.size() && plat.retenus() > 0.5 && plat.erreur() < 1.3 * essai.erreur()
                    && indices.stream().noneMatch(IndiceObjectif::focaleConnue) && essai.optiques().stream().allMatch(o -> o.angleDeVue() < 25))
                conseil = t(" Si ces photos montrent un document ou un mur, choisissez « {0} » en haut de la fenêtre.", MainView.Type.PLAT);
        }
        Apercu special = apercuSimpleSpherique(d, indices, oriente, suivi);
        if (special != null) return special;
        suivi.etape(t("Préparation de l'aperçu…"), -1);
        try (PointerScope memoire = new PointerScope()) {
            var resultat = assembleur.assembler(d.photos.stream().map(Photo::reduite).toList(), p.recadrer());
            Photo premiere = d.photos.getFirst();             // le Stitcher travaille à l'échelle des photos reçues
            double echelle = (double) premiere.largeur() / premiere.reduite().cols();
            int[] pleine = {(int) (echelle * resultat.image().cols()), (int) (echelle * resultat.image().rows())};
            return new Apercu(affichable(resultat.image()), detaillee(resultat.image()), resultat.utilisees(), pleine,
                    t("Le panorama est prêt à être enregistré.{0}{1}", conseil, (oriente ? t(" Son orientation, sa projection, ses masques, ses points et ses défauts recouverts sont sans effet "
                + ": le calage précis de ces photos a échoué.") : "")));
        }
    }

    /** Reprend le calage de l'aperçu affiché : seuls l'orientation, la projection, les tons et les masques ont changé. */
    Apercu refaire(Sphere actuelle, Demande d, Suivi suivi) throws IOException {
        suivi.etape(t("Mise à jour de l'aperçu…"), -1);
        Projet p = d.projet;
        List<Mat> reduites = actuelle.photos.stream().map(Photo::reduite).toList();
        var base = SphereStitcher.masquer(SphereStitcher.doser(actuelle.base, reduites, p.tons()), masques(p.masques(), actuelle.photos), suivi);
        return rendre(new Sphere(actuelle.photos, base, p.cadrage(),
                d.regler(actuelle.simple ? p.projectionPanorama() : p.projectionSphere()), actuelle.points, actuelle.simple, actuelle.recadrer, p.retouche(), p.tampons()), suivi);
    }

    /** Calage servant à reconnaître le type d'image ; null s'il échoue. */
    private AlignementSpherique.Resultat essayer(Demande d, List<IndiceObjectif> indices, Suivi suivi) {
        List<Mat> reduites = d.photos.stream().map(Photo::reduite).toList();
        try {
            return spherique.aligner(reduites, groupes(d.photos), indices, d.manuels(), d.ecartes(), d.gabarit(), d.serie(), d.carteGraphique, (m, f) -> suivi.etape(m, 0.5 * f));
        } catch (StitchException e) {
            return null;                              // le Stitcher donnera sa propre explication
        }
    }

    // ---- Surface plate ----

    private MosaiquePlate.Calage calerPlat(Demande d, Suivi suivi) throws StitchException {
        List<Mat> reduites = d.photos.stream().map(Photo::reduite).toList();
        Suivi debut = (m, f) -> suivi.etape(m, 0.8 * f);
        var plat = spherique.detecter(reduites, groupes(d.photos), d.serie(), d.carteGraphique, debut).aPlat();
        if (d.projet.grille() == null || plat != null && plat.utilisees().size() == d.photos.size()) return plat;
        // La grille indiquée est peut-être fausse : le résultat sans elle est gardé s'il réunit plus de photos.
        var libre = spherique.detecter(reduites, groupes(d.photos), null, d.carteGraphique, debut).aPlat();
        return plat == null || libre != null && libre.utilisees().size() > plat.utilisees().size() ? libre : plat;
    }

    /**
     * Vrai si les photos s'accordent bien mieux entre elles quand on suppose que l'appareil s'est déplacé devant une
     * surface plate. Dans le doute, un panorama : c'est de loin le cas le plus courant.
     */
    static boolean nettementPlat(MosaiquePlate.Calage plat, AlignementSpherique.Resultat panorama) {
        return plat != null && plat.utilisees().size() >= Math.max(3, panorama.utilisees().size()) && plat.retenus() > 0.5
                && panorama.erreur() > 4e-4 && 3 * plat.erreur() < panorama.erreur();
    }

    private Apercu apercuPlat(Demande d, MosaiquePlate.Calage brut, Suivi suivi) throws StitchException, IOException {
        if (brut == null)
            throw new StitchException(t("Ces photos ne semblent pas se chevaucher. Pour un document ou un mur, gardez environ un tiers de "
                + "zone commune."));
        List<Mat> reduites = d.photos.stream().map(Photo::reduite).toList();
        var calage = MosaiquePlate.harmoniser(brut, reduites);
        int[][] tailles = reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
        int[] entiere = MosaiquePlate.taille(calage, tailles(d.photos), SphereStitcher.largeurMaxExport());
        int[] detail = MosaiquePlate.tailleDetaillee(calage, tailles(d.photos), Double.MAX_VALUE);
        try (var rendu = MosaiquePlate.dessiner(calage, reduites::get, tailles, LARGEUR_APERCU, false, (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
             Rect c = cadrePlat(rendu, d.projet.recadrer()); Mat image = new Mat(rendu.image(), c).clone()) {
            double l = rendu.image().cols(), h = rendu.image().rows();
            return new Apercu(affichable(image), detaillee(image), calage.utilisees(), null, new double[]{c.x() / l, c.y() / h, c.width() / l, c.height() / h},
                    new int[]{(int) Math.round(entiere[0] * c.width() / l), (int) Math.round(entiere[1] * c.height() / h)}, 360,
                    t("Les photos sont assemblées à plat, vues bien de face.{0}", bouches(rendu)), null, calage,
                    new int[]{(int) Math.round(detail[0] * c.width() / l), (int) Math.round(detail[1] * c.height() / h)});
        }
    }

    private static Rect cadrePlat(RenduSpherique.Resultat rendu, boolean recadrer) {
        return SphereStitcher.cadre(rendu, recadrer, Cadrage.NEUTRE);
    }

    private String exporterPlat(Apercu apercu, Demande d, Enregistrement choix, Path destination, Suivi suivi) throws IOException {
        boolean fin = choix.format() != Enregistrement.Format.JPEG && choix.seizeBits() && d.photos.stream().anyMatch(Photo::fine);
        try (var rendu = MosaiquePlate.dessiner(apercu.plat, i -> images.charger(d.photos.get(i)), tailles(d.photos), SphereStitcher.largeurMaxExport(), fin, suivi);
             Rect utile = cadrePlat(rendu, d.projet.recadrer())) {
            suivi.etape(t("Enregistrement…"), 0.95);
            Fichier ecrit = ecrire(rendu.image(), utile, null, prise(d.photos, choix), d.projet.couleurs(), choix, destination);
            return t("Image enregistrée : {0} ({1}{2}", destination, ecrit, (fin ? t(", 16 bits par couleur).") : ")."));
        }
    }

    private static String bouches(RenduSpherique.Resultat rendu) {
        return rendu.bouches() == 0 ? "" : rendu.bouches() == 1 ? t(" Une petite fente entre les photos a été comblée.")
                : t(" {0} petites fentes entre les photos ont été comblées.", rendu.bouches());
    }

    private static Prise prise(List<Photo> photos, Enregistrement choix) {
        return !choix.informations() ? Prise.INCONNUE
                : Prise.commune(photos.stream().map(Photo::fichier).distinct().map(Prise::lire).toList());
    }

    private Apercu apercuSpherique(Demande d, List<IndiceObjectif> indices, Suivi suivi) throws StitchException, IOException {
        Projet p = d.projet;
        List<Photo> selection = d.photos;
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        SphereStitcher.Calage calage;
        try {
            calage = spherique.caler(reduites, groupes(selection), indices, d.manuels(), d.ecartes(), d.positions(), d.gabarit(), d.serie(), d.carteGraphique, (m, f) -> suivi.etape(m, 0.8 * f));
        } catch (StitchException e) {
            if (indices.stream().noneMatch(IndiceObjectif::impose)) throw e;
            throw new StitchException(t("{0} Vérifiez aussi l'objectif indiqué dans le menu Options.", e.getMessage()));
        }
        calage = SphereStitcher.masquer(SphereStitcher.doser(calage, reduites, p.tons()), masques(p.masques(), selection), (m, f) -> suivi.etape(m, 0.8));
        double[] pivot = pivot(p.reperes(), selection, calage, p.positions().keySet());
        return rendre(new Sphere(selection, calage, reancrer(p.cadrage(), pivot),
                d.regler(p.projectionSphere()), d.points(), false, false, reancrer(p.retouche(), pivot), reancrer(p.tampons(), pivot)), (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
    }

    /** Refait l'image d'une sphère déjà calée, après un changement d'orientation, de projection ou de retouche. */
    Apercu rendre(Sphere demandee, Suivi suivi) throws IOException {
        var calage = demandee.calage;
        var rendu = sansRetouche(demandee, suivi);
        // L'endroit à copier est cherché une fois pour toutes ici : l'enregistrement le reprendra.
        Sphere sphere = demandee.avec(Tampon.poser(rendu, demandee.cadrage, demandee.tampons));
        double perte = sphere.projection.perte(rendu), etendue = MiseAPlat.etendue(rendu);
        Fenetre entiere = sphere.projection.cible(SphereStitcher.largeurExport(calage, tailles(sphere.photos), sphere.zone()),
                sphere.projection.zone(rendu, sphere.cadrage), SphereStitcher.largeurMaxExport());
        Fenetre.Zone calculee = rendu.place().zone();
        Fenetre detail = sphere.projection.planete() ? entiere : sphere.projection.cible(largeurDetaillee(sphere), Fenetre.Zone.ENTIERE, 0);
        Panorama.Niveau petit;
        try (Mat reduit = images.reduire(rendu.image(), Pivot.LARGEUR)) {
            petit = ImageService.niveau(reduit);
        }
        try (var projete = sphere.projection.appliquer(rendu, sphere.cadrage, LARGEUR_APERCU);
             Rect c = sphere.cadre(projete); Mat image = new Mat(projete.image(), c).clone()) {
            Fenetre montre = projete.place().decouper(c);
            double l = montre.largeur(), h = montre.hauteur();
            double[] cadre = {montre.x() / l, montre.y() / h, montre.l() / l, montre.h() / h};
            return new Apercu(affichable(image), detaillee(image), calage.utilisees(), sphere, cadre,
                    new int[]{(int) Math.round(entiere.largeur() * cadre[2]), (int) Math.round(entiere.hauteur() * cadre[3])}, etendue,
                    message(sphere, projete.couverture(), perte) + bouches(projete) + (SphereStitcher.nonRemplace(sphere.base) < 1e-4 ? ""
                            : " " + t(RESTE))
                            + (sphere.tampons.stream().allMatch(t -> t.deplacement() != null) ? ""
                            : t(" Rien ne ressemble au tour d'un des défauts entourés : cliquez sur l'endroit à copier."))
                            + reprises(calage) + " " + optiques(calage), new Pivot(petit, calculee, sphere.projection, cadre), null,
                    new int[]{(int) Math.round(detail.largeur() * cadre[2]), (int) Math.round(detail.hauteur() * cadre[3])});
        }
    }

    /** Rendu d'un aperçu avant d'y recouvrir les défauts, gardé pour que la retouche suive les curseurs. */
    private record Fond(SphereStitcher.Calage base, Cadrage cadrage, Retouche retouche, RenduSpherique.Resultat rendu) {
    }

    private Fond fond;

    /** Une copie, à modifier librement. */
    private RenduSpherique.Resultat sansRetouche(Sphere s, Suivi suivi) throws IOException {
        if (fond == null || fond.base != s.base || fond.cadrage != s.cadrage || fond.retouche != s.retouche) {
            if (fond != null) fond.rendu.close();
            fond = null;                                   // en cas d'échec du rendu
            fond = new Fond(s.base, s.cadrage, s.retouche, s.avec(List.of()).retoucher(spherique.apercu(s.calage, s.zone(), LARGEUR_APERCU, suivi), s.solReduit()));
        }
        var r = fond.rendu;
        return new RenduSpherique.Resultat(r.image().clone(), r.masque().clone(), r.couverture(), r.bouches(), r.place());
    }

    private static String reprises(SphereStitcher.Calage calage) {
        int n = calage.alignement().reprises().size();
        Grille g = calage.alignement().grille();
        if (n > 0 && g != null) return n == 1 ? t(" Une photo sans raccord est placée d'après la grille de {0} × {1} photos.", g.colonnes(), g.rangees())
                : t(" {0} photos sans raccord sont placées d'après la grille de {1} × {2} photos.", n, g.colonnes(), g.rangees());
        return n == 0 ? "" : n == 1 ? t(" Une photo sans raccord est placée comme dans le projet repris.")
                : t(" {0} photos sans raccord sont placées comme dans le projet repris.", n);
    }

    /** Phrase qui résume le résultat : part de la sphère couverte et part que la projection ne montre pas. */
    static String message(Sphere sphere, double couverture, double perte) {
        if (sphere.simple)
            return t("Le panorama est prêt à être enregistré.{0}", (perte < 0.02 ? "" : t(" La projection « {0} » ne montre pas tout : il manque environ {1} % de la vue.", sphere.projection, Math.round(100 * perte))));
        String vide = t("les zones noires n'ont pas été photographiées ou pas raccordées.");
        return (couverture > 0.9999 ? t("Sphère complète, prête à être enregistrée.")
                : t("Sphère couverte à {0} % : {1}", Langue.decimal(Math.floor(couverture * 1000) / 10), vide))
                + (sphere.projection.planete() ? t(" « Choisir le centre » fait tourner la planète.") : "");
    }

    /** Panorama simple que le Stitcher d'OpenCV ne sait pas traiter, ou à orienter ; null s'il convient. */
    private Apercu apercuSimpleSpherique(Demande d, List<IndiceObjectif> indices, boolean oriente, Suivi suivi) throws IOException {
        Projet p = d.projet;
        List<Photo> selection = d.photos;
        List<Mat> reduites = selection.stream().map(Photo::reduite).toList();
        SphereStitcher.Calage calage;
        try {
            var alignement = spherique.aligner(reduites, groupes(selection), indices, d.manuels(), d.ecartes(), d.gabarit(), d.serie(), d.carteGraphique, (m, f) -> suivi.etape(m, 0.8 * f));
            var piles = FusionExpositions.detecter(reduites, alignement);
            int vues = alignement.utilisees().size() - piles.stream().mapToInt(pile -> pile.autres().length).sum();
            boolean toutes = alignement.utilisees().size() == selection.size();
            boolean special = oriente || p.grille() != null || !alignement.reprises().isEmpty() || !piles.isEmpty() || toutes && alignement.optiques().size() > 1
                    || toutes && selection.stream().mapToLong(photo -> (long) photo.largeur() * photo.hauteur()).sum() > PIXELS_STITCHER
                    || toutes && selection.stream().anyMatch(Photo::fine)      // le Stitcher ne connaît que les 8 bits
                    || alignement.optiques().stream().anyMatch(o -> o.type() != Objectif.Type.RECTILIGNE);
            if (!special || vues < 2) return null;
            calage = SphereStitcher.recentrer(spherique.completer(reduites, alignement, (m, f) -> suivi.etape(m, 0.8 * f)));
        } catch (StitchException e) {
            return null;                              // le Stitcher donnera sa propre explication
        }
        calage = SphereStitcher.masquer(SphereStitcher.doser(calage, reduites, p.tons()), masques(p.masques(), selection), (m, f) -> suivi.etape(m, 0.8));
        double[] pivot = pivot(p.reperes(), selection, calage, Set.of());
        return rendre(new Sphere(selection, calage, reancrer(p.cadrage(), pivot),
                d.regler(p.projectionPanorama()), d.points(), true, p.recadrer(), null, reancrer(p.tampons(), pivot)), (m, f) -> suivi.etape(m, 0.8 + 0.2 * f));
    }

    /** Proche de la taille d'affichage : JavaFX réduit mal les grandes images, qui paraîtraient trop dures. */
    private Image affichable(Mat image) {
        try (Mat reduite = images.reduire(image, COTE_AFFICHE)) {
            return images.versImage(reduite);
        }
    }

    private Image detaillee(Mat image) {
        if (Math.max(image.cols(), image.rows()) <= COTE_AFFICHE) return null;
        try (Mat reduite = images.reduire(image, LARGEUR_APERCU)) {       // le Stitcher peut dépasser la taille d'une texture
            return images.versImage(reduite);
        }
    }

    /** Phrase qui nomme les objectifs reconnus. */
    static String optiques(SphereStitcher.Calage calage) {
        List<String> noms = calage.alignement().optiques().stream()
                .map(o -> t(o.type().libelle) + ", %.0f°".formatted(o.angleDeVue())).distinct().toList();
        return (noms.size() == 1 ? t("Optique détectée : ") : t("Optiques détectées : ")) + String.join(" ; ", noms) + "."
                + (calage.piles().isEmpty() ? "" : t(" Expositions fusionnées pour {0} vue(s).", calage.piles().size()));
    }

    /** Numérote les objectifs : même numéro pour les photos de même signature. */
    static int[] groupes(List<Photo> photos) {
        List<String> signatures = photos.stream().map(Photo::optique).distinct().toList();
        return photos.stream().mapToInt(p -> signatures.indexOf(p.optique())).toArray();
    }

    /** Rotation de chaque photo placée, d'après son identifiant. */
    static Map<String, double[]> rotations(List<Photo> photos, SphereStitcher.Calage calage) {
        Map<String, double[]> r = new HashMap<>();
        for (int i : calage.alignement().utilisees()) r.put(photos.get(i).id(), calage.alignement().rotations()[i]);
        return r;
    }

    /** Un nouveau calage part d'un autre repère : compense, d'après une photo commune, pour garder la même image. */
    static double[] pivot(Map<String, double[]> anciens, List<Photo> photos, SphereStitcher.Calage calage, Set<String> placees) {
        for (int i : calage.alignement().utilisees()) {
            String id = photos.get(i).id();
            if (anciens.containsKey(id) && !placees.contains(id))
                return Rotation.produit(calage.alignement().rotations()[i], Rotation.transposee(anciens.get(id)));
        }
        return null;
    }

    /** Même orientation à l'écran, quand un nouveau calage a tourné le repère de {@code pivot}. */
    static Cadrage reancrer(Cadrage cadrage, double[] pivot) {
        return cadrage == Cadrage.NEUTRE || pivot == null ? cadrage : cadrage.apres(pivot);
    }

    /** Même endroit du sol, quand un nouveau calage a tourné le repère de {@code pivot}. */
    static Retouche reancrer(Retouche retouche, double[] pivot) {
        return retouche == null || pivot == null ? retouche : retouche.apres(pivot);
    }

    /** Mêmes défauts recouverts, quand un nouveau calage a tourné le repère de {@code pivot}. */
    static List<Tampon> reancrer(List<Tampon> tampons, double[] pivot) {
        return pivot == null ? tampons : tampons.stream().map(t -> t.apres(pivot)).toList();
    }

    /** Objectif présumé de chaque groupe, dans l'ordre de {@link #groupes} : la réponse de l'utilisateur, sinon l'EXIF. */
    private static List<IndiceObjectif> indices(List<Photo> photos, Map<String, IndiceObjectif> objectifsChoisis) {
        Map<String, IndiceObjectif> parOptique = new LinkedHashMap<>();
        for (Photo p : photos) parOptique.merge(p.optique(), p.indice(), (a, b) -> a.focaleConnue() ? a : b);
        parOptique.replaceAll((optique, lu) -> objectifsChoisis.getOrDefault(optique, lu));
        return List.copyOf(parOptique.values());
    }

    /** Masques des photos de la sélection, par rang. */
    static Map<Integer, Masque> masques(Map<String, Masque> masques, List<Photo> selection) {
        Map<Integer, Masque> parIndice = new HashMap<>();
        for (int i = 0; i < selection.size(); i++) {
            Masque m = masques.get(selection.get(i).id());
            if (m != null) parIndice.put(i, m);
        }
        return parIndice;
    }

    // ---- Enregistrement ----

    /** Refait en pleine résolution l'image d'un aperçu, puis l'écrit ; renvoie un message pour l'utilisateur. */
    String enregistrer(Apercu apercu, Demande d, Enregistrement choix, Path destination, Suivi suivi) throws StitchException, IOException {
        CarteGraphique.activer(d.carteGraphique);
        if (choix.taille() == Enregistrement.Taille.DETAILS) {
            Fenetre place = placeDetaillee(apercu, d, choix, choix.format() == Enregistrement.Format.JPEG);
            if (place != null && !tientEnMemoire(place, apercu.plat != null)) return exporterGrand(apercu, d, choix, place, destination, suivi);
        }
        if (apercu.sphere != null) return exporterSphere(apercu.sphere, d.projet.couleurs(), choix, destination, suivi);
        if (apercu.plat != null) return exporterPlat(apercu, d, choix, destination, suivi);
        try (PointerScope memoire = new PointerScope()) {
            List<Mat> pleines = new ArrayList<>();
            for (Photo photo : d.photos) {
                suivi.etape(t("Lecture de {0}…", photo.nom()), (double) pleines.size() / (d.photos.size() + 1));
                try (Mat pleine = images.charger(photo)) {
                    pleines.add(ImageService.en8Bits(pleine));
                }
            }
            suivi.etape(t("Assemblage en pleine résolution…"), -1);
            var resultat = assembleur.assembler(pleines, d.projet.recadrer());
            suivi.etape(t("Enregistrement…"), -1);
            Enregistrement.Limites limites = Reperage.reporter(choix.limites(), images.depuisImage(apercu.image), resultat.image());
            Fichier ecrit = ecrire(resultat.image(), new Rect(0, 0, resultat.image().cols(), resultat.image().rows()),
                    resultat.champ(), prise(d.photos, choix), d.projet.couleurs(), choix.avec(limites), destination);
            String ecartees = nomsEcartes(d.photos, resultat.utilisees());
            return t("Panorama enregistré : {0} ({1}).{2}", destination, ecrit, (ecartees.isEmpty() ? "" : t(" Photos non raccordées : {0}.", ecartees)));
        }
    }

    /** Image équirectangulaire et sa place dans la sphère, null si on l'ignore. */
    record Vue(Mat image, Champ champ) implements AutoCloseable {
        @Override
        public void close() {
            image.close();
        }
    }

    /** Panorama vu de l'intérieur, d'après les photos réduites, quelle que soit la projection choisie. */
    Vue interieur(Sphere calee, Demande d, int largeurMax) throws StitchException, IOException {
        Vue vue = interieurNeutre(calee, d, largeurMax);
        d.projet.couleurs().appliquer(vue.image);
        return vue;
    }

    private Vue interieurNeutre(Sphere calee, Demande d, int largeurMax) throws StitchException, IOException {
        if (calee == null) try (PointerScope memoire = new PointerScope()) {
            var resultat = assembleur.assembler(d.photos.stream().map(Photo::reduite).toList(), d.projet.recadrer());
            return new Vue(resultat.image().clone().retainReference(), resultat.champ());
        }
        try (var rendu = calee.retoucher(spherique.apercu(calee.calage, calee.zone(), largeurMax, (m, f) -> { }), calee.solReduit())) {
            Champ champ = Champ.de(rendu.place());
            if (!calee.simple) return new Vue(rendu.image().clone(), champ);
            try (Rect c = SphereStitcher.cadre(rendu, calee.recadrer, calee.cadrage); Mat image = new Mat(rendu.image(), c)) {
                return new Vue(image.clone(), champ.decouper(c));
            }
        }
    }

    /** Taille et champ visuel d'une image enregistrée ; champ null s'il est inconnu ou sans objet. */
    record Fichier(int largeur, int hauteur, Champ champ) {
        @Override
        public String toString() {
            return t("{0} × {1} pixels{2}", largeur, hauteur, (champ == null ? "" : t(", champ visuel {0}", champ)));
        }
    }

    /** Applique les limites, la taille et les couleurs choisies à la partie {@code utile} de l'image, modifiée, puis l'écrit. */
    Fichier ecrire(Mat image, Rect utile, Champ champ, Prise prise, Couleurs couleurs, Enregistrement choix, Path destination) throws IOException {
        try (Rect dedans = choix.limites().dans(utile.width(), utile.height());
             Rect garde = new Rect(utile.x() + dedans.x(), utile.y() + dedans.y(), dedans.width(), dedans.height());
             Mat partie = new Mat(image, garde)) {
            int[] t = choix.reduire(garde.width(), garde.height());
            Champ place = champ == null ? null : champ.decouper(garde).reduire(t[0], t[1]);
            if (t[0] == garde.width() && t[1] == garde.height()) {
                couleurs.appliquer(partie);
                images.enregistrer(partie, place, prise, choix, destination);
            } else try (Mat reduite = images.redimensionner(partie, t[0], t[1])) {
                couleurs.appliquer(reduite);
                images.enregistrer(reduite, place, prise, choix, destination);
            }
            return new Fichier(t[0], t[1], place);
        }
    }

    /** Largeur et hauteur en pleine taille de chaque photo. */
    static int[][] tailles(List<Photo> photos) {
        return photos.stream().map(p -> new int[]{p.largeur(), p.hauteur()}).toArray(int[][]::new);
    }

    private String exporterSphere(Sphere calee, Couleurs couleurs, Enregistrement choix, Path destination, Suivi suivi) throws IOException {
        boolean jpeg = choix.format() == Enregistrement.Format.JPEG;
        boolean fin = !jpeg && choix.seizeBits() && calee.photos.stream().anyMatch(Photo::fine);
        String profondeur = fin ? t(", 16 bits par couleur).") : ").";
        var projection = calee.projection;
        var brut = dessiner(calee, fin, suivi);
        if (!projection.directe()) suivi.etape(t("Mise à plat…"), 0.93);
        try (var rendu = projection.appliquer(brut, calee.cadrage, SphereStitcher.largeurMaxExport()); Rect utile = calee.cadre(rendu)) {
            suivi.etape(t("Enregistrement…"), 0.95);
            // Hors projection directe, pas de métadonnées 360° : les visionneuses déformeraient l'image.
            Champ champ = projection.directe() ? Champ.de(rendu.place()) : null;
            Fichier ecrit = ecrire(rendu.image(), utile, champ, prise(calee.photos, choix), couleurs, choix, destination);
            if (!projection.directe())
                return t("Image enregistrée : {0} (projection « {1} », {2}{3}{4}", destination, projection, ecrit, profondeur, (calee.simple ? "" : t(" Pour une visionneuse 360°, choisissez la projection « {0} ».", ProjectionSortie.EQUIRECTANGULAIRE)));
            if (calee.simple) return t("Panorama enregistré : {0} ({1}{2}", destination, ecrit, profondeur);
            return t("Photo sphérique enregistrée : {0} ({1}{2}{3}", destination, ecrit, profondeur, (jpeg ? "" : t(" Pour une visionneuse 360°, enregistrez aussi en JPEG.")));
        }
    }

    /** Sphère, ou partie photographiée d'un panorama, en pleine résolution, sol retouché compris. */
    private RenduSpherique.Resultat dessiner(Sphere calee, boolean fin, Suivi suivi) throws IOException {
        var brut = spherique.dessiner(i -> images.charger(calee.photos.get(i)), tailles(calee.photos), calee.calage, calee.zone(),
                SphereStitcher.largeurMaxExport(), fin, suivi);
        if (!calee.retouchee() && calee.tampons.isEmpty()) return brut;
        suivi.etape(t("Retouches…"), 0.92);
        if (!calee.retouchee()) return calee.retoucher(brut, null);
        try (Mat sol = lireSol(calee.retouche.fichier())) {
            return calee.retoucher(brut, sol);
        }
    }

    // ---- Images plus grandes que la mémoire ----

    /** Largeur de la sphère entière qui garde tous les détails des photos. */
    private static int largeurDetaillee(Sphere s) {
        return RenduSpherique.largeurIdeale(s.calage.alignement(), tailles(s.photos), 1 << 24);
    }

    /**
     * Partie à enregistrer de l'image qui garde tous les détails ; null si le moteur ne sait pas la calculer par morceaux.
     *
     * @param jpeg réduit l'image à ce que permet ce format
     */
    static Fenetre placeDetaillee(Apercu apercu, Demande d, Enregistrement choix, boolean jpeg) {
        Sphere s = apercu.sphere;
        if (s == null && apercu.plat == null || s != null && s.projection.planete()) return null;
        double[] c = apercu.cadre;
        Enregistrement.Limites m = choix.limites();
        // Sans bord noir, le cadre de l'aperçu est juste à un pixel près : un liseré apparaîtrait.
        double retrait = d.projet.recadrer() && (s == null || s.simple) ? 1 / Math.max(apercu.image.getWidth(), apercu.image.getHeight()) : 0;
        Fenetre.Zone zone = new Fenetre.Zone(c[0] + c[2] * Math.max(retrait, m.gauche()), c[1] + c[3] * Math.max(retrait, m.haut()),
                c[0] + c[2] * Math.min(1 - retrait, m.droite()), c[1] + c[3] * Math.min(1 - retrait, m.bas()));
        int[][] tailles = tailles(d.photos);
        double echelle = 1;
        for (int essai = 0; ; essai++) {
            Fenetre f;
            if (s != null) f = s.projection.cible((int) (largeurDetaillee(s) * echelle) / 64 * 64, zone, 0);
            else {
                int[] entiere = MosaiquePlate.tailleDetaillee(apercu.plat, tailles, Double.MAX_VALUE);
                if (echelle < 1) entiere = MosaiquePlate.tailleDetaillee(apercu.plat, tailles, echelle * Math.max(entiere[0], entiere[1]));
                f = zone.dans(entiere[0], entiere[1]);
            }
            double pixels = (double) f.l() * f.h(), trop = Math.min((double) Ecrivain.COTE_JPEG / Math.max(f.l(), f.h()), Math.sqrt(Ecrivain.PIXELS_JPEG / pixels));
            if (jpeg && trop < 1 && essai < 5) {
                echelle *= 0.999 * trop;
                continue;
            }
            return f;
        }
    }

    /** Vrai si cette partie peut être calculée d'un coup, sans rien perdre. */
    private static boolean tientEnMemoire(Fenetre f, boolean plat) {
        int max = SphereStitcher.largeurMaxExport(), cote = Math.max(f.l(), f.h());
        return (double) f.l() * f.h() <= max / 2.0 * max && cote <= (plat ? max : RenduSpherique.COTE_MAX);
    }

    /** Prépare le calcul par morceaux de cette partie de l'image. */
    GrandeImage grande(Apercu apercu, Demande d, Fenetre place, boolean fin, Suivi suivi) throws IOException {
        long memoire = SphereStitcher.memoire() / 5;
        suivi.etape(t("Préparation du calcul par morceaux…"), 0);
        if (apercu.plat != null) {
            List<Mat> reduites = d.photos.stream().map(Photo::reduite).toList();
            int[][] petites = reduites.stream().map(m -> new int[]{m.cols(), m.rows()}).toArray(int[][]::new);
            int[] taille = MosaiquePlate.taille(apercu.plat, petites, LARGEUR_APERCU);
            var petit = MosaiquePlate.assembler(apercu.plat, reduites::get, petites, Fenetre.entiere(taille[0], taille[1]), false, (m, f) -> { });
            return new GrandeImage.Plate(apercu.plat, i -> images.charger(d.photos.get(i)), tailles(d.photos), memoire, place, petit, fin, d.projet.couleurs(), suivi);
        }
        Sphere s = apercu.sphere;
        // De la partie on déduit la sphère : c'est elle qui fixe la finesse.
        int largeur = s.projection.directe() ? place.largeur() : 64 * (int) Math.round(Math.PI * place.largeur() / s.projection.demiLargeur() / 64);
        return new GrandeImage.Spherique(s, spherique, i -> images.charger(s.photos.get(i)), tailles(s.photos), memoire, largeur, place,
                s.retouchee() ? lireSol(s.retouche.fichier()) : null, spherique.apercuBrut(s.calage, s.zone(), LARGEUR_APERCU), fin, d.projet.couleurs(), suivi);
    }

    String exporterGrand(Apercu apercu, Demande d, Enregistrement choix, Fenetre place, Path destination, Suivi suivi) throws IOException {
        boolean jpeg = choix.format() == Enregistrement.Format.JPEG;
        boolean fin = !jpeg && choix.seizeBits() && d.photos.stream().anyMatch(Photo::fine);
        double octets = 3.0 * place.l() * place.h() * (fin ? 2 : 1) * (jpeg ? 0.1 : choix.compression() == Enregistrement.Compression.AUCUNE ? 1 : 0.4);
        Path dossier = destination.toAbsolutePath().getParent(), provisoire = Files.createTempFile(dossier, "panorama", ".partiel");
        try {
            if (Files.getFileStore(dossier).getUsableSpace() < octets)
                throw new IOException(t("Il n'y a pas assez de place sur le disque : il en faut environ {0} Go.", Langue.decimal(Math.ceil(octets / 1e8) / 10)));
            Champ champ = apercu.sphere != null && apercu.sphere.projection.directe() ? Champ.de(place) : null;
            Prise prise = prise(d.photos, choix);
            String description = ImageService.description(champ);
            try (GrandeImage image = grande(apercu, d, place, fin, suivi)) {
                switch (choix.format()) {
                    case JPEG -> Ecrivain.jpeg(image, choix.qualite(), ImageService.segments(champ, place.l(), place.h(), prise.exif(description)), provisoire);
                    case PNG -> Ecrivain.png(image, choix.compression(), prise, description, provisoire);
                    case TIFF -> Ecrivain.tiff(image, choix.compression(), prise, description, provisoire, false);
                }
            }
            Files.move(provisoire, destination, StandardCopyOption.REPLACE_EXISTING);
            int[] tout = apercu.detail;
            boolean reduite = jpeg && place.l() < 0.98 * (choix.limites().droite() - choix.limites().gauche()) * tout[0];
            return t("Image enregistrée : {0} ({1}, soit {2} millions de pixels).", destination, new Fichier(place.l(), place.h(), champ),
                    Math.round((double) place.l() * place.h() / 1e6))
                    + (reduite ? t(" Le JPEG ne permet pas plus grand : choisissez TIFF pour garder tous les détails.") : "");
        } finally {
            Files.deleteIfExists(provisoire);
        }
    }

    // ---- Retouche du sol ----

    /** Image du sol retouchée, vérifiée : une image recadrée ne se reposerait pas au bon endroit. */
    private Mat lireSol(Path fichier) throws IOException {
        Mat image = images.charger(fichier);
        if (Math.abs((double) image.cols() / image.rows() - 1) > 0.005) {
            image.close();
            throw new IOException(t("L'image du nadir doit rester carrée : ne la recadrez pas ({0}).", fichier));
        }
        return image;
    }

    /** Charge l'image retouchée pour l'aperçu. */
    Retouche remettreSol(Retouche place, Path fichier) throws IOException {
        try (Mat image = lireSol(fichier); Mat reduite = images.reduire(image, Retouche.COTE_APERCU)) {
            return place.avec(fichier, ImageService.en8Bits(reduite));
        }
    }

    /** Enregistre le sol vu d'en haut, à la finesse du panorama ; renvoie un message pour l'utilisateur. */
    String extraireSol(Sphere calee, Retouche place, boolean carteGraphique, Path destination, Suivi suivi) throws IOException {
        CarteGraphique.activer(carteGraphique);
        boolean fin = Enregistrement.Format.de(destination) == Enregistrement.Format.TIFF && calee.photos.stream().anyMatch(Photo::fine);
        try (var brut = dessiner(calee, fin, suivi)) {
            suivi.etape(t("Enregistrement…"), 0.95);
            try (Mat image = place.extraire(brut, calee.cadrage, Retouche.cote(brut.image().cols()))) {
                images.enregistrer(image, destination);
                return t("Sol enregistré : {0} ({1} × {2} pixels). Retouchez cette image sans la recadrer, puis choisissez « "
                + "Remettre le nadir retouché… ».", destination, image.cols(), image.rows());
            }
        }
    }

    // ---- Faces de cube ----

    /** Suffixes et sens habituels des logiciels de visite virtuelle ; {@code versSphere} mène de la face à la sphère. */
    enum Face {
        DEVANT("_f", 1, 0, 0, 0, 1, 0, 0, 0, 1), DERRIERE("_b", -1, 0, 0, 0, 1, 0, 0, 0, -1),
        DROITE("_r", 0, 0, 1, 0, 1, 0, -1, 0, 0), GAUCHE("_l", 0, 0, -1, 0, 1, 0, 1, 0, 0),
        HAUT("_u", 1, 0, 0, 0, 0, -1, 0, 1, 0), BAS("_d", Retouche.VERS_LE_SOL);

        /** Ajouté au nom de fichier choisi. */
        final String suffixe;
        /** Rotation du repère de la face vers celui de la sphère. */
        final double[] versSphere;

        Face(String suffixe, double... versSphere) {
            this.suffixe = suffixe;
            this.versSphere = versSphere;
        }

        /** {@code nom} : fichier choisi par l'utilisateur, dont l'extension est la bonne. */
        Path fichier(Path nom) {
            String entier = nom.getFileName().toString();
            int point = entier.lastIndexOf('.');
            return nom.resolveSibling(entier.substring(0, point) + suffixe + entier.substring(point));
        }
    }

    private static final int FACE_MAX = 8192;

    /** Écrit les six faces en pleine résolution, d'après l'orientation affichée ; renvoie un message pour l'utilisateur. */
    String exporterCube(Sphere calee, Couleurs couleurs, boolean carteGraphique, Enregistrement choix, Path nom, Suivi suivi) throws IOException {
        CarteGraphique.activer(carteGraphique);
        boolean fin = choix.format() != Enregistrement.Format.JPEG && choix.seizeBits() && calee.photos.stream().anyMatch(Photo::fine);
        try (var brut = dessiner(calee, fin, suivi)) {
            couleurs.appliquer(brut.image());
            int cote = Math.min(FACE_MAX, 2 * (int) Math.round(brut.image().cols() / (2 * Math.PI)));     // rien de perdu au milieu des faces
            Prise prise = prise(calee.photos, choix);
            for (Face f : Face.values()) {
                suivi.etape(t("Enregistrement des six faces…"), 0.94 + 0.01 * f.ordinal());
                try (Mat image = Retouche.vue(brut.image(), f.versSphere, cote)) {
                    images.enregistrer(image, null, prise, choix, f.fichier(nom));
                }
            }
            return t("Six faces de {0} × {1} pixels enregistrées, de {2} (devant) à {3} (sol).", cote, cote, Face.DEVANT.fichier(nom), Face.BAS.fichier(nom).getFileName());
        }
    }

    // ---- Page web ----

    /** Assemble en pleine résolution et enferme le résultat dans une page web ; renvoie un message pour l'utilisateur. */
    String publier(Apercu apercu, Demande d, Path page, Suivi suivi) throws StitchException, IOException {
        Path image = Files.createTempFile("panocreator", ".jpg");
        try {
            Sphere s = apercu.sphere;                      // la page montre l'intérieur : la projection n'y sert pas
            Apercu droit = s == null ? apercu : new Apercu(apercu.image, null, apercu.utilisees, s.avec(new MiseAPlat(
                    s.simple ? ProjectionSortie.SPHERIQUE : ProjectionSortie.EQUIRECTANGULAIRE)), apercu.cadre, apercu.pleine, apercu.etendue, "", null, null, apercu.pleine);
            // Plus grand, le fichier deviendrait lourd à charger et les téléphones le réduiraient. Sans le lieu : la page est publique.
            enregistrer(droit, d, new Enregistrement(Enregistrement.Format.JPEG, 88, Enregistrement.Compression.NORMALE, false,
                    Enregistrement.Taille.GRANDE, 0, Enregistrement.Limites.ENTIERES, false), image, suivi);
            Champ champ = ImageService.lireChamp(image);
            if (champ == null) try (Mat m = images.charger(image)) {
                champ = Champ.suppose(m.cols(), m.rows());
            }
            String nom = page.getFileName().toString();
            PageWeb.ecrire(page, nom.replaceFirst("\\.html?$", ""), Files.readAllBytes(image), champ);
            return t("Page web enregistrée : {0} ({1} Mo). Ouvrez-la dans un navigateur, envoyez-la ou mettez-la sur votre site : elle contient tout.",
                    page, Langue.decimal(Files.size(page) / 1048576.0));
        } finally {
            Files.deleteIfExists(image);
        }
    }

    /**
     * Découpe l'image, avec tous ses détails, en petits carrés dans un dossier, et écrit à côté la page qui les montre ;
     * renvoie un message pour l'utilisateur.
     */
    String publierDetails(Apercu apercu, Demande d, Path page, Suivi suivi) throws StitchException, IOException {
        CarteGraphique.activer(d.carteGraphique);
        String nom = page.getFileName().toString().replaceFirst("\\.html?$", "");
        Path parent = page.toAbsolutePath().getParent(), carres = parent.resolve(nom + "-images");
        if (Files.exists(carres)) throw new IOException(t("Le dossier {0} existe déjà : choisissez un autre nom de page.", carres.getFileName()));
        var choix = new Enregistrement(Enregistrement.Format.JPEG, 97, Enregistrement.Compression.NORMALE, false, Enregistrement.Taille.DETAILS, 0,
                d.projet.enregistrement().limites(), false);
        Fenetre place = placeDetaillee(apercu, d, choix, false);
        Path provisoire = Files.createTempDirectory(parent, "carres");
        try {
            boolean tour = apercu.sphere != null && apercu.sphere.projection.directe() && place.tour();
            int nombre;
            try (GrandeImage image = place != null ? grande(apercu, d, place, false, suivi) : enMemoire(apercu, d, choix, suivi)) {
                nombre = Tuiles.ecrire(image, provisoire);
                Tuiles.page(page, nom, carres.getFileName().toString(), image.largeur(), image.hauteur(), tour);
            }
            Files.move(provisoire, carres);
            return t("Page web enregistrée : {0}, avec {1} petites images dans le dossier {2}. Gardez-les toujours ensemble, sur votre disque comme sur votre site.",
                    page, nombre, carres.getFileName());
        } finally {
            if (Files.exists(provisoire)) try (var restes = Files.walk(provisoire)) {
                for (Path p : restes.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    /** Image que le moteur ne sait faire que d'un seul tenant. */
    private GrandeImage enMemoire(Apercu apercu, Demande d, Enregistrement choix, Suivi suivi) throws StitchException, IOException {
        Path fichier = Files.createTempFile("panocreator", ".jpg");
        try {
            enregistrer(apercu, d, choix, fichier, suivi);
            return new GrandeImage.EnMemoire(images.charger(fichier), suivi);
        } finally {
            Files.deleteIfExists(fichier);
        }
    }

    // ---- Projets et lots ----

    /** @param absentes noms des fichiers du projet qui manquent ou sont illisibles */
    record Ouvert(Projet projet, List<Photo> photos, List<String> absentes) {
    }

    /** Ouvre un projet et lit ses photos ; celles qui manquent sont nommées dans le résultat. */
    Ouvert ouvrir(Path fichier, Suivi suivi) throws IOException {
        Projet projet = Projet.lire(fichier);
        List<Photo> lues = new ArrayList<>();
        List<String> absentes = new ArrayList<>();
        Map<Path, List<Photo>> parFichier = new HashMap<>();      // deux photos peuvent venir du même fichier
        for (int i = 0; i < projet.photos().size(); i++) {
            Projet.Reference r = projet.photos().get(i);
            suivi.etape(t("Lecture de {0}…", r.fichier().getFileName()), (double) i / projet.photos().size());
            if (!parFichier.containsKey(r.fichier())) {
                try {
                    parFichier.put(r.fichier(), images.importer(r.fichier()));
                } catch (IOException | RuntimeException e) {
                    parFichier.put(r.fichier(), List.of());
                }
            }
            parFichier.get(r.fichier()).stream().filter(p -> p.partie() == r.partie()).findFirst()
                    .ifPresentOrElse(lues::add, () -> absentes.add(r.fichier().getFileName() + t(r.partie().suffixe)));
        }
        Retouche sol = projet.retouche();
        if (sol != null && sol.posee()) try {
            projet = projet.avec(remettreSol(sol, sol.fichier()));
        } catch (IOException | RuntimeException e) {
            absentes.add(sol.fichier().getFileName().toString());
            projet = projet.avec(sol.sansImage());
        }
        return new Ouvert(projet, lues, absentes);
    }

    /** Traite un dossier ou un projet sans reprendre les réglages d'un autre. Rend la phrase à afficher. */
    String traiter(Path source, Enregistrement.Format format, boolean carteGraphique, Suivi suivi) throws StitchException, IOException {
        return traiter(source, format, null, false, carteGraphique, suivi);
    }

    /**
     * Assemble un dossier de photos ou un projet, du début à la fin ; renvoie un message pour l'utilisateur.
     *
     * @param modele  projet dont les dossiers reprennent les réglages ; null pour tout laisser automatique
     * @param masques reprendre aussi ses masques
     */
    String traiter(Path source, Enregistrement.Format format, Projet modele, boolean masques, boolean carteGraphique, Suivi suivi)
            throws StitchException, IOException {
        Demande d;
        String remarque = "";
        if (Files.isDirectory(source)) {
            List<Photo> lues = new ArrayList<>();
            List<String> refusees = new ArrayList<>();
            List<Path> fichiers = Lots.photos(source);
            for (int i = 0; i < fichiers.size(); i++) {
                suivi.etape(t("Lecture de {0}…", fichiers.get(i).getFileName()), (double) i / fichiers.size());
                try {
                    lues.addAll(images.importer(fichiers.get(i)));
                } catch (IOException | RuntimeException e) {
                    refusees.add(fichiers.get(i).getFileName().toString());
                }
            }
            if (!refusees.isEmpty()) remarque = t(" Fichiers illisibles : {0}.", String.join(", ", refusees));
            Projet projet = Projet.vierge(lues, Enregistrement.parDefaut(format));
            if (modele != null) {
                projet = projet.selon(modele, lues, masques);
                if (projet.enregistrement().format() != format)
                    projet = projet.avec(Enregistrement.parDefaut(format).avec(projet.enregistrement().limites()));
                remarque += modele.ecartDeNombre(lues.size());
            }
            d = new Demande(projet, lues, carteGraphique);
        } else {
            Ouvert o = ouvrir(source, suivi);
            if (!o.absentes.isEmpty()) throw new StitchException(t("Fichiers introuvables : {0}.", String.join(", ", o.absentes)));
            d = new Demande(o.projet, o.photos, carteGraphique);
        }
        if (d.photos.size() < 2) throw new StitchException(t("Il faut au moins deux photos{0}{1}", (d.projet.exclues().isEmpty() ? "." : t(" non écartées.")), remarque));
        Apercu apercu = calculer(d, suivi);
        String ecartees = nomsEcartes(d.photos, apercu.utilisees);
        if ((apercu.sphere != null || apercu.plat != null) && !ecartees.isEmpty()) remarque = t(" Photos non raccordées : {0}.{1}", ecartees, remarque);
        Enregistrement choix = d.projet.enregistrement();
        return enregistrer(apercu, d, choix, Lots.destination(source, choix.format()), suivi) + remarque;
    }

    /** Message pour l'utilisateur. */
    static String expliquer(Throwable erreur) {
        return switch (erreur) {
            case StitchException e -> e.getMessage();
            case OutOfMemoryError e -> t("Mémoire insuffisante : essayez avec moins de photos ou des photos plus petites.");
            case java.nio.file.NoSuchFileException e -> t("Fichier ou dossier introuvable : {0}", e.getFile());
            case java.nio.file.AccessDeniedException e -> t("Accès refusé : {0}", e.getFile());
            case IOException e -> t("Lecture ou écriture impossible. {0}", e.getMessage());
            default -> t("Erreur inattendue : {0}", erreur);
        };
    }

    /** Noms des photos qui n'ont pas pu être placées, séparés par des virgules. */
    static String nomsEcartes(List<Photo> selection, Set<Integer> utilisees) {
        return IntStream.range(0, selection.size()).filter(i -> !utilisees.contains(i))
                .mapToObj(i -> selection.get(i).nom())
                .collect(Collectors.joining(", "));
    }
}
