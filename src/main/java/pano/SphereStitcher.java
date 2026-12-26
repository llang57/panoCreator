package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Rect;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;

import static org.bytedeco.opencv.global.opencv_imgproc.boundingRect;

/** Assemble une photo sphérique 360° × 180° : calage sur les photos réduites, rendu à la taille voulue. */
class SphereStitcher {

    /** Calage indépendant de la résolution : celui de l'aperçu resservira à l'export. */
    record Calage(AlignementSpherique.Resultat alignement, Exposition exposition, Coutures coutures) {
    }

    private record Memoire(List<Mat> photos, AlignementSpherique.Detection detection) {
    }

    private Memoire memoire;        // évite de tout recomparer après l'ajout d'un point manuel
    private final RenduSpherique rendu = new RenduSpherique();

    /** Toutes les photos sont supposées prises avec le même objectif. */
    Calage caler(List<Mat> reduites, boolean carteGraphique, Suivi suivi) throws StitchException {
        return caler(reduites, new int[reduites.size()], List.of(), Map.of(), Position.NEUTRE, carteGraphique, suivi);
    }

    /**
     * @param groupes     numéro d'objectif de chaque photo
     * @param positions   orientation donnée à la main, par indice ; ignorée si la photo se raccorde autrement
     * @param orientation rotation appliquée à tout le panorama
     */
    Calage caler(List<Mat> reduites, int[] groupes, List<AlignementSpherique.Manuel> manuels,
                 Map<Integer, Position> positions, Position orientation, boolean carteGraphique, Suivi suivi)
            throws StitchException {
        var alignement = aligner(reduites, groupes, manuels, carteGraphique, suivi);
        double[][] rotations = alignement.rotations();
        double[] monde = orientation.rotation();
        for (int i = 0; i < rotations.length; i++)
            if (rotations[i] != null) rotations[i] = Rotation.produit(monde, rotations[i]);
        positions.forEach((i, position) -> {
            if (rotations[i] == null) rotations[i] = position.rotation();
        });
        return completer(reduites, alignement, suivi);
    }

    /** Première partie du calage : orientation des photos et objectif. */
    AlignementSpherique.Resultat aligner(List<Mat> reduites, int[] groupes,
                                         List<AlignementSpherique.Manuel> manuels, boolean carteGraphique, Suivi suivi) throws StitchException {
        if (reduites.size() > RenduSpherique.PHOTOS_MAX)
            throw new StitchException("Trop de photos : " + RenduSpherique.PHOTOS_MAX + " au maximum.");
        var aligneur = new AlignementSpherique(carteGraphique);
        if (memoire == null || !memoire.photos.equals(reduites))
            memoire = new Memoire(List.copyOf(reduites), aligneur.detecter(reduites, groupes, suivi));
        return aligneur.aligner(memoire.detection, manuels, suivi);
    }

    /** Seconde partie : luminosité et raccords. */
    Calage completer(List<Mat> reduites, AlignementSpherique.Resultat alignement, Suivi suivi) {
        suivi.etape("Harmonisation de la luminosité…", 0.95);
        Exposition exposition = Exposition.estimer(reduites, alignement);
        return new Calage(alignement, exposition,
                Coutures.calculer(reduites, alignement, exposition, (m, f) -> suivi.etape(m, 0.95 + 0.05 * f)));
    }

    /** Fait pivoter un panorama partiel pour que la zone vide tombe derrière, au raccord ±180°. */
    static Calage recentrer(Calage calage) {
        Coutures c = calage.coutures;
        int l = c.largeur(), h = c.hauteur(), debut = 0, vide = 0, meilleurDebut = 0, meilleur = 0;
        boolean[] occupee = new boolean[l];
        for (int y = h / 6; y < h * 5 / 6; y++)
            for (int x = 0; x < l; x++) occupee[x] |= c.zone(x, y) != Coutures.VIDE;
        for (int x = 0; x < 2 * l; x++) {                 // deux tours : la zone vide peut chevaucher le bord
            if (occupee[x % l]) vide = 0;
            else if (++vide == 1) debut = x;
            if (vide > meilleur && vide <= l) {
                meilleur = vide;
                meilleurDebut = debut;
            }
        }
        if (meilleur == 0) return calage;
        int decalage = (meilleurDebut + meilleur / 2) % l;      // cette colonne passe au bord gauche
        byte[] zones = new byte[l * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < l; x++) zones[y * l + x] = c.zones()[y * l + (x + decalage) % l];
        double[] pivot = Rotation.exponentielle(0, -2 * Math.PI * decalage / l, 0);
        double[][] rotations = calage.alignement.rotations().clone();
        for (int i = 0; i < rotations.length; i++)
            if (rotations[i] != null) rotations[i] = Rotation.produit(pivot, rotations[i]);
        var a = calage.alignement;
        return new Calage(new AlignementSpherique.Resultat(a.objectifs(), a.groupes(), rotations, a.erreur(), a.ecarts()),
                calage.exposition, new Coutures(l, h, zones));
    }

    /** Partie utile d'un panorama partiel : sans aucun bord noir, ou simplement là où il y a une image. */
    static Mat decouper(RenduSpherique.Resultat rendu, boolean sansBordNoir) {
        Rect cadre = sansBordNoir ? PanoramaStitcher.cadreUtile(rendu.masque()) : boundingRect(rendu.masque());
        return cadre.width() > 0 && cadre.height() > 0 ? new Mat(rendu.image(), cadre).clone() : rendu.image().clone();
    }

    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage,
                                     int largeurMax, Suivi suivi) throws IOException {
        int largeur = RenduSpherique.largeurIdeale(calage.alignement, tailles, largeurMax);
        return rendu.dessiner(source, tailles, calage.alignement, calage.exposition, calage.coutures, largeur, suivi);
    }

    /** Plus grande largeur raisonnable : la fusion demande environ 25 octets par pixel de panorama. */
    static int largeurMaxExport() {
        long memoire = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getTotalMemorySize() >> 30;
        return memoire >= 20 ? 16384 : memoire >= 11 ? 12288 : 8192;
    }
}
