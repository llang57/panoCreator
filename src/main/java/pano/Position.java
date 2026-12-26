package pano;

/**
 * Orientation donnée à la main à une photo sans détail, en degrés.
 *
 * @param azimut    0 au centre du panorama, positif vers la droite
 * @param elevation 0 à l'horizon, 90 au zénith, -90 au nadir
 * @param roulis    inclinaison de l'appareil, positive dans le sens horaire
 */
record Position(double azimut, double elevation, double roulis) {

    static final Position NEUTRE = new Position(0, 0, 0);

    double[] rotation() {
        return Rotation.produit(Rotation.exponentielle(0, Math.toRadians(azimut), 0),
                Rotation.produit(Rotation.exponentielle(Math.toRadians(elevation), 0, 0),
                        Rotation.exponentielle(0, 0, Math.toRadians(roulis))));
    }
}
