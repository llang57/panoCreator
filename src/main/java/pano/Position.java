package pano;

/**
 * Orientation donnée à la main à une photo sans détail, en degrés.
 *
 * @param azimut    0 au centre du panorama, positif vers la droite
 * @param elevation 0 à l'horizon, 90 au zénith, -90 au nadir
 * @param roulis    inclinaison de l'appareil, positive dans le sens horaire
 */
record Position(double azimut, double elevation, double roulis) {

    /** Rotation de l'appareil vers le monde. */
    double[] rotation() {
        return Rotation.produit(Rotation.exponentielle(0, Math.toRadians(azimut), 0),
                Rotation.produit(Rotation.exponentielle(Math.toRadians(elevation), 0, 0),
                        Rotation.exponentielle(0, 0, Math.toRadians(roulis))));
    }

    /** Réciproque de {@link #rotation()}. Au zénith et au nadir, azimut et roulis se confondent : le roulis vaut 0. */
    static Position depuis(double[] r) {
        double elevation = Math.asin(Math.clamp(-r[5], -1, 1));
        boolean vertical = Math.abs(r[5]) > 1 - 1e-9;
        return new Position(Math.toDegrees(vertical ? Math.atan2(-r[6], r[0]) : Math.atan2(r[2], r[8])),
                Math.toDegrees(elevation), vertical ? 0 : Math.toDegrees(Math.atan2(r[3], r[4])));
    }

    /** Même visée après une rotation du panorama. */
    Position tournee(double[] rotation) {
        return depuis(Rotation.produit(rotation, rotation()));
    }
}
