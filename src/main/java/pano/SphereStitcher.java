package pano;

import org.bytedeco.opencv.opencv_core.Mat;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;

/** Assemble une photo sphérique 360° × 180° : calage sur les photos réduites, rendu à la taille voulue. */
class SphereStitcher {

    /** Calage indépendant de la résolution : celui de l'aperçu resservira à l'export. */
    record Calage(AlignementSpherique.Resultat alignement, Exposition exposition, Coutures coutures) {
    }

    private record Memoire(List<Mat> photos, AlignementSpherique.Detection detection) {
    }

    private Memoire memoire;        // évite de tout recomparer après l'ajout d'un point manuel
    private final RenduSpherique rendu = new RenduSpherique();

    Calage caler(List<Mat> reduites, boolean carteGraphique, Suivi suivi) throws StitchException {
        return caler(reduites, List.of(), Map.of(), carteGraphique, suivi);
    }

    /** @param positions orientation donnée à la main, par indice ; ignorée si la photo se raccorde autrement */
    Calage caler(List<Mat> reduites, List<AlignementSpherique.Manuel> manuels, Map<Integer, Position> positions,
                 boolean carteGraphique, Suivi suivi) throws StitchException {
        if (reduites.size() > RenduSpherique.PHOTOS_MAX)
            throw new StitchException("Trop de photos : " + RenduSpherique.PHOTOS_MAX + " au maximum.");
        var aligneur = new AlignementSpherique(carteGraphique);
        if (memoire == null || !memoire.photos.equals(reduites))
            memoire = new Memoire(List.copyOf(reduites), aligneur.detecter(reduites, suivi));
        var alignement = aligneur.aligner(memoire.detection, manuels, suivi);
        positions.forEach((i, position) -> {
            if (alignement.rotations()[i] == null) alignement.rotations()[i] = position.rotation();
        });
        suivi.etape("Harmonisation de la luminosité…", 0.95);
        Exposition exposition = Exposition.estimer(reduites, alignement);
        return new Calage(alignement, exposition,
                Coutures.calculer(reduites, alignement, exposition, (m, f) -> suivi.etape(m, 0.95 + 0.05 * f)));
    }

    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage,
                                     int largeurMax, Suivi suivi) throws IOException {
        int cote = 0;
        for (int i : calage.alignement.utilisees()) cote = Math.max(cote, Math.max(tailles[i][0], tailles[i][1]));
        int largeur = RenduSpherique.largeurIdeale(calage.alignement.objectif(), cote, largeurMax);
        return rendu.dessiner(source, tailles, calage.alignement, calage.exposition, calage.coutures, largeur, suivi);
    }

    /** Plus grande largeur raisonnable : la fusion demande environ 25 octets par pixel de panorama. */
    static int largeurMaxExport() {
        long memoire = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getTotalMemorySize() >> 30;
        return memoire >= 20 ? 16384 : memoire >= 11 ? 12288 : 8192;
    }
}
