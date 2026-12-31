package pano;

import java.util.Arrays;

/**
 * Coupe minimale d'un graphe par l'algorithme de Boykov et Kolmogorov, rapide sur les grilles d'images.
 * Deux arbres poussent depuis la source (côté 0) et le puits (côté 1) ; quand ils se touchent,
 * du flot passe et les branches rompues sont rattachées ou libérées.
 */
final class CoupeMinimale {

    private static final int AUCUN = -1, RACINE = -2, ORPHELIN = -3;

    private final int[] premier, suivant, vers, capacite;
    private final int[] terminal;              // capacité vers la source (> 0) ou vers le puits (< 0)
    private final int[] parent, date, distance;
    private final boolean[] puits, actif;
    private final int[] file;                  // nœuds actifs, tampon circulaire
    private int tete, attente;
    private int[] orphelins = new int[1024];
    private int debutOrphelins, finOrphelins;
    private int aretes, temps;

    /** Prépare un graphe vide. */
    CoupeMinimale(int noeuds, int aretesMax) {
        premier = new int[noeuds];
        Arrays.fill(premier, AUCUN);
        suivant = new int[2 * aretesMax];
        vers = new int[2 * aretesMax];
        capacite = new int[2 * aretesMax];
        terminal = new int[noeuds];
        parent = new int[noeuds];
        date = new int[noeuds];
        distance = new int[noeuds];
        puits = new boolean[noeuds];
        actif = new boolean[noeuds];
        file = new int[noeuds];
    }

    /** Coût payé si le nœud finit du côté 0, et coût payé s'il finit du côté 1. */
    void choix(int noeud, int cout0, int cout1) {
        terminal[noeud] += cout1 - cout0;
    }

    /** Coût payé si a est du côté 0 et b du côté 1. */
    void separation(int a, int b, int cout) {
        if (cout <= 0) return;
        vers[aretes] = b;
        capacite[aretes] = cout;
        suivant[aretes] = premier[a];
        premier[a] = aretes++;
        vers[aretes] = a;
        suivant[aretes] = premier[b];
        premier[b] = aretes++;
    }

    /** Vrai pour les nœuds placés du côté 1 ; à coût égal, un nœud reste du côté 0. */
    boolean[] couper() {
        for (int i = 0; i < premier.length; i++) {
            parent[i] = terminal[i] == 0 ? AUCUN : RACINE;
            puits[i] = terminal[i] < 0;
            distance[i] = 1;
            if (terminal[i] != 0) activer(i);
        }
        int courant = AUCUN;
        while (true) {
            if (courant == AUCUN || parent[courant] == AUCUN) {
                courant = prochain();
                if (courant == AUCUN) break;
            }
            int pont = croitre(courant);
            temps++;
            if (pont == AUCUN) {
                courant = AUCUN;
                continue;
            }
            augmenter(pont);
            while (debutOrphelins < finOrphelins) adopter(orphelins[debutOrphelins++]);
            debutOrphelins = finOrphelins = 0;
        }
        boolean[] cote = new boolean[premier.length];
        for (int i = 0; i < cote.length; i++) cote[i] = parent[i] != AUCUN && puits[i];
        return cote;
    }

    private void activer(int i) {
        if (actif[i]) return;
        actif[i] = true;
        file[(tete + attente++) % file.length] = i;
    }

    private int prochain() {
        while (attente > 0) {
            int i = file[tete];
            tete = (tete + 1) % file.length;
            attente--;
            actif[i] = false;
            if (parent[i] != AUCUN) return i;
        }
        return AUCUN;
    }

    /** Étend l'arbre autour de i ; renvoie l'arête orientée source → puits si les deux arbres se touchent. */
    private int croitre(int i) {
        for (int e = premier[i]; e >= 0; e = suivant[e]) {
            if (capacite[puits[i] ? e ^ 1 : e] <= 0) continue;
            int j = vers[e];
            if (parent[j] == AUCUN) {
                puits[j] = puits[i];
                rattacher(j, e ^ 1, i);
                activer(j);
            } else if (puits[j] != puits[i]) {
                return puits[i] ? e ^ 1 : e;
            } else if (date[j] <= date[i] && distance[j] > distance[i]) {
                rattacher(j, e ^ 1, i);                  // chemin plus court vers la racine
            }
        }
        return AUCUN;
    }

    private void rattacher(int enfant, int arete, int i) {
        parent[enfant] = arete;
        date[enfant] = date[i];
        distance[enfant] = distance[i] + 1;
    }

    private void augmenter(int pont) {
        int flot = capacite[pont];
        int i = vers[pont ^ 1];
        for (; parent[i] != RACINE; i = vers[parent[i]]) flot = Math.min(flot, capacite[parent[i] ^ 1]);
        flot = Math.min(flot, terminal[i]);
        for (i = vers[pont]; parent[i] != RACINE; i = vers[parent[i]]) flot = Math.min(flot, capacite[parent[i]]);
        flot = Math.min(flot, -terminal[i]);

        capacite[pont] -= flot;
        capacite[pont ^ 1] += flot;
        for (i = vers[pont ^ 1]; parent[i] != RACINE; ) {
            int e = parent[i];
            capacite[e] += flot;
            capacite[e ^ 1] -= flot;
            if (capacite[e ^ 1] == 0) detacher(i);
            i = vers[e];
        }
        terminal[i] -= flot;
        if (terminal[i] == 0) detacher(i);
        for (i = vers[pont]; parent[i] != RACINE; ) {
            int e = parent[i];
            capacite[e ^ 1] += flot;
            capacite[e] -= flot;
            if (capacite[e] == 0) detacher(i);
            i = vers[e];
        }
        terminal[i] += flot;
        if (terminal[i] == 0) detacher(i);
    }

    private void detacher(int i) {
        parent[i] = ORPHELIN;
        if (finOrphelins == orphelins.length) orphelins = Arrays.copyOf(orphelins, 2 * orphelins.length);
        orphelins[finOrphelins++] = i;
    }

    /** Cherche un nouveau parent relié à la racine ; à défaut, libère le nœud et ses enfants. */
    private void adopter(int i) {
        int choix = AUCUN, min = Integer.MAX_VALUE;
        for (int e = premier[i]; e >= 0; e = suivant[e]) {
            if (capacite[puits[i] ? e : e ^ 1] <= 0) continue;
            int j = vers[e];
            if (puits[j] != puits[i] || parent[j] == AUCUN) continue;
            int d = profondeur(j);
            if (d < 0) continue;
            if (d < min) {
                min = d;
                choix = e;
            }
            for (int k = j; date[k] != temps; k = vers[parent[k]]) {
                date[k] = temps;
                distance[k] = d--;
            }
        }
        parent[i] = choix;
        if (choix != AUCUN) {
            date[i] = temps;
            distance[i] = min + 1;
            return;
        }
        for (int e = premier[i]; e >= 0; e = suivant[e]) {
            int j = vers[e];
            if (puits[j] != puits[i] || parent[j] == AUCUN) continue;
            if (capacite[puits[i] ? e : e ^ 1] > 0) activer(j);
            if (parent[j] >= 0 && vers[parent[j]] == i) detacher(j);
        }
    }

    /** Distance à la racine, ou -1 si la branche est rompue. */
    private int profondeur(int j) {
        int d = 0;
        while (true) {
            if (date[j] == temps) return d + distance[j];
            int e = parent[j];
            d++;
            if (e == RACINE) {
                date[j] = temps;
                distance[j] = 1;
                return d;
            }
            if (e == ORPHELIN) return -1;
            j = vers[e];
        }
    }
}
