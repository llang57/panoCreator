package pano;

import org.bytedeco.opencv.opencv_core.Mat;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.List;

/** Assemble une photo sphérique 360° × 180° : calage sur les photos réduites, rendu à la taille voulue. */
class SphereStitcher {

    /** Calage indépendant de la résolution : celui de l'aperçu resservira à l'export. */
    record Calage(AlignementSpherique.Resultat alignement, Exposition exposition) {
    }

    private final RenduSpherique rendu = new RenduSpherique();

    Calage caler(List<Mat> reduites, boolean carteGraphique, Suivi suivi) throws StitchException {
        if (reduites.size() > RenduSpherique.PHOTOS_MAX)
            throw new StitchException("Trop de photos : " + RenduSpherique.PHOTOS_MAX + " au maximum.");
        var alignement = new AlignementSpherique(carteGraphique).aligner(reduites, suivi);
        suivi.etape("Harmonisation de la luminosité…", 0.95);
        return new Calage(alignement, Exposition.estimer(reduites, alignement));
    }

    RenduSpherique.Resultat dessiner(RenduSpherique.Source source, int[][] tailles, Calage calage,
                                     int largeurMax, Suivi suivi) throws IOException {
        int cote = 0;
        for (int i : calage.alignement.utilisees()) cote = Math.max(cote, Math.max(tailles[i][0], tailles[i][1]));
        int largeur = RenduSpherique.largeurIdeale(calage.alignement.objectif(), cote, largeurMax);
        return rendu.dessiner(source, tailles, calage.alignement, calage.exposition, largeur, suivi);
    }

    /** Plus grande largeur raisonnable : la fusion demande environ 25 octets par pixel de panorama. */
    static int largeurMaxExport() {
        long memoire = ((com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean())
                .getTotalMemorySize() >> 30;
        return memoire >= 20 ? 16384 : memoire >= 11 ? 12288 : 8192;
    }
}
