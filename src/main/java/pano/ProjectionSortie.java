package pano;

import java.util.List;

/** Façons de mettre la sphère à plat proposées à l'utilisateur, et réglage de chacune. {@link MiseAPlat} fait le calcul. */
enum ProjectionSortie {

    SPHERIQUE("Sphérique", "Convient à tous les panoramas."),
    CYLINDRIQUE("Cylindrique", "Garde leur hauteur aux bâtiments. Jusqu'à un tour complet, si la vue n'est pas trop haute.",
            "Largeur de la vue", "°", 40, 360, 360),
    PANINI("Panini", "Aspect naturel pour une rue, une place ou une pièce, jusqu'à 220° de large.",
            "Effet Panini", " %", 0, 200, 100),
    PLANE("Plane", "Toutes les lignes droites restent droites. Pour une vue de moins de 100° : au-delà, les bords s'étirent.",
            "Largeur de la vue", "°", 40, 150, 130),

    EQUIRECTANGULAIRE("Image 360°", "La seule que les visionneuses 360° reconnaissent."),
    PLANETE("Petite planète", "Le sol forme une boule au milieu de l'image, le ciel l'entoure.",
            "Taille de la planète", " %", 15, 90, 41),
    TUNNEL("Planète inversée", "Le ciel est au milieu de l'image, le sol l'entoure.",
            "Taille du ciel", " %", 15, 90, 41);

    static final List<ProjectionSortie> POUR_PANORAMA = List.of(SPHERIQUE, CYLINDRIQUE, PANINI, PLANE);
    static final List<ProjectionSortie> POUR_SPHERE = List.of(EQUIRECTANGULAIRE, PLANETE, TUNNEL);

    final String description;
    /** Nom du réglage, ou null s'il n'y en a pas. */
    final String reglage;
    final String unite;
    final double min, max, depart;
    private final String libelle;

    ProjectionSortie(String libelle, String description) {
        this(libelle, description, null, "", 0, 0, 0);
    }

    ProjectionSortie(String libelle, String description, String reglage, String unite, double min, double max, double depart) {
        this.libelle = libelle;
        this.description = description;
        this.reglage = reglage;
        this.unite = unite;
        this.min = min;
        this.max = max;
        this.depart = depart;
    }

    /** Vrai si le rendu équirectangulaire est gardé tel quel. */
    boolean directe() {
        return reglage == null;
    }

    /** Vrai si le réglage est un angle, inutile au-delà de ce que montrent les photos. */
    boolean enLargeur() {
        return this == CYLINDRIQUE || this == PLANE;
    }

    @Override
    public String toString() {
        return libelle;
    }
}
