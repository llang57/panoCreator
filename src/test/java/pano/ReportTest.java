package pano;

import org.bytedeco.opencv.opencv_core.Mat;
import org.bytedeco.opencv.opencv_core.Point2f;
import org.bytedeco.opencv.opencv_core.Rect;
import org.bytedeco.opencv.opencv_core.Scalar;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.bytedeco.opencv.global.opencv_core.*;
import static org.bytedeco.opencv.global.opencv_imgproc.getRotationMatrix2D;
import static org.bytedeco.opencv.global.opencv_imgproc.warpAffine;
import static org.junit.jupiter.api.Assertions.*;

class ReportTest {

    private static final double ANGLE = Math.toRadians(12), ECHELLE = 1.1;

    /** Point de la photo tournée et agrandie autour de son centre, puis coordonnées dans les deux photos. */
    private static double[] couple(double u, double v) {
        double c = ECHELLE * Math.cos(ANGLE), s = ECHELLE * Math.sin(ANGLE);
        return new double[]{u, v, c * u + s * v, -s * u + c * v};          // OpenCV tourne en sens antihoraire
    }

    @Test
    void retrouveLeDetailDApresLesPointsPoses() {
        Mat a = new Mat(PanoramaStitcherTest.scene(1), new Rect(300, 0, 800, 600)).clone(), b = new Mat();
        warpAffine(a, b, getRotationMatrix2D(new Point2f(399.5f, 299.5f), Math.toDegrees(ANGLE), ECHELLE), a.size());
        // Points posés à la main, donc à quelques pixels près.
        List<double[]> poses = List.of(couple(-0.3, -0.1), couple(0.25, 0.15));
        poses.get(0)[2] += 0.006;
        poses.get(1)[3] -= 0.006;
        double[] attendu = couple(0.05, -0.12);
        var e = Report.estimer(Report.parPoints(poses), a, b, 0.05, -0.12);
        assertTrue(e.reconnu());
        assertEquals(attendu[2], e.u(), 0.0015);
        assertEquals(attendu[3], e.v(), 0.0015);
        assertNull(Report.estimer(Report.parPoints(poses), a, b, -0.49, -0.37), "hors de l'autre photo");
        assertNull(Report.parPoints(List.of()));
    }

    /** Un seul point : simple décalage. Sans ressemblance, la position prévue est donnée pour approximative. */
    @Test
    void neReconnaitPasNImporteQuoi() {
        Mat a = new Mat(PanoramaStitcherTest.scene(1), new Rect(0, 0, 800, 600)).clone();
        Mat decalee = new Mat(PanoramaStitcherTest.scene(1), new Rect(200, 0, 800, 600)).clone();
        var lien = Report.parPoints(List.of(new double[]{0.1, 0.1, 0.1 - 0.25 + 0.03, 0.1 - 0.02}));
        var e = Report.estimer(lien, a, decalee, 0.2, -0.1);
        assertTrue(e.reconnu());
        assertEquals(-0.05, e.u(), 0.0015);
        assertEquals(-0.1, e.v(), 0.0015);
        e = Report.estimer(lien, a, new Mat(600, 800, CV_8UC3, Scalar.all(128)), 0.2, -0.1);
        assertFalse(e.reconnu());
        assertEquals(-0.02, e.u(), 1e-9);
        assertFalse(Report.estimer(lien, new Mat(600, 800, CV_8UC3, Scalar.all(128)), a, 0.2, -0.1).reconnu(), "zone unie");
    }
}
