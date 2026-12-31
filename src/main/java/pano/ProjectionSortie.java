package pano;

import static pano.Langue.t;

import java.util.List;

/** Façons de mettre la sphère à plat proposées à l'utilisateur, et réglage de chacune. {@link MiseAPlat} fait le calcul. */
enum ProjectionSortie {

    SPHERIQUE("Sphérique", "Convient à tous les panoramas."),
    CYLINDRIQUE("Cylindrique", "Garde leur hauteur aux bâtiments. Jusqu'à un tour complet, si la vue n'est pas trop haute.",
            "Largeur de la vue", true, 40, 360, 360),
    PANINI("Panini", "Aspect naturel pour une rue, une place ou une pièce, jusqu'à 220° de large.",
            "Effet Panini", false, 0, 200, 100),
    PLANE("Plane", "Toutes les lignes droites restent droites. Pour une vue de moins de 100° : au-delà, les bords s'étirent.",
            "Largeur de la vue", true, 40, 150, 130),

    EQUIRECTANGULAIRE("Image 360°", "La seule que les visionneuses 360° reconnaissent."),
    PLANETE("Petite planète", "Le sol forme une boule au milieu de l'image, le ciel l'entoure.",
            "Taille de la planète", false, 15, 90, 41),
    TUNNEL("Planète inversée", "Le ciel est au milieu de l'image, le sol l'entoure.",
            "Taille du ciel", false, 15, 90, 41);

    /** Projections proposées pour un panorama. */
    static final List<ProjectionSortie> POUR_PANORAMA = List.of(SPHERIQUE, CYLINDRIQUE, PANINI, PLANE);
    /** Projections proposées pour une photo sphérique. */
    static final List<ProjectionSortie> POUR_SPHERE = List.of(EQUIRECTANGULAIRE, PLANETE, TUNNEL);

    /** Explication donnée à l'utilisateur. */
    final String description;
    /** Nom du réglage, ou null s'il n'y en a pas. */
    final String reglage;
    /** Réglage en degrés, sinon en pourcentage. */
    private final boolean degres;
    /** Bornes et valeur de départ du réglage. */
    final double min, max, depart;
    private final String libelle;

    ProjectionSortie(String libelle, String description) {
        this(libelle, description, null, false, 0, 0, 0);
    }

    ProjectionSortie(String libelle, String description, String reglage, boolean degres, double min, double max, double depart) {
        this.libelle = libelle;
        this.description = description;
        this.reglage = reglage;
        this.degres = degres;
        this.min = min;
        this.max = max;
        this.depart = depart;
    }

    /** Vrai si le rendu équirectangulaire est gardé tel quel. */
    boolean directe() {
        return reglage == null;
    }

    /** Vrai si le réglage est un angle, faux si c'est un pourcentage. */
    boolean enDegres() {
        return degres;
    }

    /** Vrai si le réglage est un angle, inutile au-delà de ce que montrent les photos. */
    boolean enLargeur() {
        return this == CYLINDRIQUE || this == PLANE;
    }

    @Override
    public String toString() {
        return t(libelle);
    }
}
