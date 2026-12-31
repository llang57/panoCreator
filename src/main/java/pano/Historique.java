package pano;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BiPredicate;

/** États successifs d'un travail, pour annuler et rétablir. */
class Historique<T> {

    private static final int MAX = 50;

    private final Deque<T> avant = new ArrayDeque<>(), apres = new ArrayDeque<>();
    private final BiPredicate<T, T> semblables;
    private T courant;

    /** @param semblables vrai si l'utilisateur n'a rien changé entre les deux états */
    Historique(BiPredicate<T, T> semblables) {
        this.semblables = semblables;
    }

    /** Oublie tout et repart de cet état. */
    void recommencer(T etat) {
        avant.clear();
        apres.clear();
        courant = etat;
    }

    /** Ajoute une étape si l'état a changé. */
    void noter(T etat) {
        if (!semblables.test(courant, etat)) {
            avant.push(courant);
            if (avant.size() > MAX) avant.removeLast();
            apres.clear();
        }
        courant = etat;
    }

    /** Corrige l'étape en cours : le programme a changé quelque chose, pas l'utilisateur. */
    void corriger(T etat) {
        courant = etat;
    }

    /** Vrai s'il y a une étape à annuler. */
    boolean peutAnnuler() {
        return !avant.isEmpty();
    }

    /** Vrai s'il y a une étape à rétablir. */
    boolean peutRetablir() {
        return !apres.isEmpty();
    }

    /** État à rétablir. */
    T annuler() {
        apres.push(courant);
        return courant = avant.pop();
    }

    /** Refait l'étape annulée en dernier et la rend. */
    T retablir() {
        avant.push(courant);
        return courant = apres.pop();
    }
}
