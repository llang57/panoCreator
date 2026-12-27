package pano;

/**
 * Orientation choisie pour l'image de sortie. Les directions suivent la convention de {@link RenduSpherique} :
 * x à droite, y en bas, z au centre de l'image.
 *
 * @param niveau           remet l'horizon droit
 * @param vue              amène ensuite le point choisi au centre
 * @param centreHorizontal le centre a été choisi : un panorama simple est découpé symétriquement autour de lui
 * @param centreVertical   de même en hauteur
 */
record Cadrage(double[] niveau, double[] vue, boolean centreHorizontal, boolean centreVertical) {

    static final Cadrage NEUTRE = new Cadrage(Rotation.identite(), Rotation.identite(), false, false);

    /** Rotation du calage automatique vers l'image de sortie. */
    double[] rotation() {
        return Rotation.produit(vue, niveau);
    }

    /** Fait tourner l'image autour de son centre, en degrés, dans le sens horaire. */
    Cadrage pencher(double degres) {
        return tourner(Rotation.exponentielle(0, 0, Math.toRadians(degres)));
    }

    /** Fait monter ce qui est au centre de l'image, en degrés. */
    Cadrage basculer(double degres) {
        return tourner(Rotation.exponentielle(Math.toRadians(degres), 0, 0));
    }

    /** Fait glisser l'image vers la droite, en degrés ; ce qui arrive au milieu devient le centre choisi. */
    Cadrage tourner(double degres) {
        return new Cadrage(niveau, Rotation.produit(Rotation.exponentielle(0, Math.toRadians(degres), 0), vue), true, centreVertical);
    }

    private Cadrage tourner(double[] r) {
        double[] dansNiveau = Rotation.produit(Rotation.transposee(vue), Rotation.produit(r, vue));
        return new Cadrage(Rotation.produit(dansNiveau, niveau), vue, centreHorizontal, centreVertical);
    }

    /**
     * Amène au centre la direction visible en (u, v) sur l'image de sortie entière, de 0 à 1.
     *
     * @param garderHorizon ne centre qu'horizontalement, pour que l'horizon reste droit et à mi-hauteur
     */
    Cadrage centrer(double u, double v, boolean garderHorizon) {
        double lon = (u - 0.5) * 2 * Math.PI, lat = (v - 0.5) * Math.PI;
        double[] d = Rotation.appliquer(Rotation.transposee(vue),
                new double[]{Math.cos(lat) * Math.sin(lon), Math.sin(lat), Math.cos(lat) * Math.cos(lon)});
        double[] nouvelle = Rotation.exponentielle(0, -Math.atan2(d[0], d[2]), 0);
        if (!garderHorizon)
            nouvelle = Rotation.produit(Rotation.exponentielle(Math.asin(Math.clamp(d[1], -1, 1)), 0, 0), nouvelle);
        return new Cadrage(niveau, nouvelle, true, !garderHorizon);
    }

    /** Même image de sortie quand un nouveau calage a tourné de {@code ancienVersNouveau}. */
    Cadrage apres(double[] ancienVersNouveau) {
        return new Cadrage(Rotation.produit(niveau, Rotation.transposee(ancienVersNouveau)), vue, centreHorizontal, centreVertical);
    }
}
