package pano;

/**
 * Dosage des expositions fusionnées, de -1 à 1 par famille de tons : vers -1 le ton vient de la photo
 * la plus sombre, vers 1 de la plus claire, à 0 du mélange automatique.
 */
record Tons(double clairs, double moyens, double fonces) {

    static final Tons NEUTRE = new Tons(0, 0, 0);

    /** Dosage pour une luminosité de 0 (noir) à 1 (blanc) ; les trois familles se fondent l'une dans l'autre. */
    double dosage(double luminosite) {
        double sombre = 1 - transition(luminosite, 0.15, 0.5), claire = transition(luminosite, 0.5, 0.85);
        return fonces * sombre + clairs * claire + moyens * (1 - sombre - claire);
    }

    private static double transition(double x, double debut, double fin) {
        double t = Math.clamp((x - debut) / (fin - debut), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
