package pano;

/** Reçoit l'avancement d'un calcul ; peut lever CancellationException pour l'interrompre. */
@FunctionalInterface
interface Suivi {
    /** @param fraction entre 0 et 1 */
    void etape(String message, double fraction);
}
