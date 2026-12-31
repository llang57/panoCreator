/**
 * Assemblage de panoramas et de photos sphériques.
 * <p>
 * {@link pano.MainController} relie la fenêtre ({@link pano.MainView}) à {@link pano.Assemblage}, qui fait tout le calcul
 * à partir d'une demande, sans toucher à l'interface. Il choisit entre trois moteurs : {@link pano.PanoramaStitcher} pour les
 * panoramas ordinaires, {@link pano.SphereStitcher} pour les sphères et les cas plus difficiles, {@link pano.MosaiquePlate} pour
 * les documents et les murs.
 * <p>
 * Repère commun : x à droite, y en bas, z devant. Les rotations sont des matrices 3×3 rangées par lignes, de l'appareil vers
 * le monde ; les focales et les distances sur la photo sont des fractions de son grand côté.
 */
package pano;
