# Pano Creator

Logiciel d'assemblage de photographies panoramiques : panoramas simples et photos
sphériques 360° × 180°, avec calage entièrement automatique.

## Lancer

Prérequis : JDK 23 ou plus récent, Maven.

    mvn javafx:run

## Utiliser

1. Déposez vos photos dans la fenêtre, dans n'importe quel ordre.
2. L'aperçu se calcule tout seul. Les photos non raccordées sont signalées.
3. Cliquez sur « Enregistrer le panorama… » : l'assemblage est refait en pleine résolution.

Conseils de prise de vue : pivotez sur place, gardez le même zoom et environ un tiers
de zone commune entre deux photos.

## Photos sphériques 360°

Choisissez « Photo sphérique 360° ». Le logiciel retrouve seul l'orientation de chaque photo,
le type d'optique (classique, fisheye plein format ou circulaire), la focale et la distorsion.
Il harmonise l'exposition et le vignettage, met l'horizon à niveau, puis produit un JPEG 2:1
portant les métadonnées reconnues par les visionneuses 360°.

Prises de vue indicatives, en pivotant toujours autour de l'objectif :

| Optique | Photos |
|---|---|
| Classique, environ 65° de champ | 3 rangées de 12 (horizon, +45°, -45°), plus zénith et nadir |
| Fisheye plein format (180° en diagonale) | 6 autour, plus zénith et nadir |
| Fisheye circulaire (180° et plus) | 4 autour, plus zénith |

Toutes les photos doivent avoir le même objectif et le même zoom.

## Carte graphique

Si une carte compatible OpenCL (NVIDIA, AMD, Intel) est détectée, elle accélère la comparaison
des photos. Décochez la case pour tout calculer sur le processeur ; le résultat est équivalent.

Formats lus : JPEG, PNG, TIFF, BMP, WebP. Le HEIC (iPhone) n'est pas pris en charge.

## Créer un exécutable Windows

    mvn package
    jpackage --type app-image --name PanoCreator --input target/app --main-jar pano-creator.jar --main-class pano.Launcher --java-options "--enable-native-access=ALL-UNNAMED" --java-options "--sun-misc-unsafe-memory-access=allow" --dest target/dist

Le programme se trouve dans `target/dist/PanoCreator/PanoCreator.exe`. Copiez le dossier
entier pour l'installer ailleurs ; Java n'est pas nécessaire sur l'autre poste.

## Limites

- Zones sans détail (plafond blanc, ciel uni) : les photos concernées ne peuvent pas être
  raccordées et sont signalées. Il n'y a pas de points de contrôle manuels.
- Objets proches ou en mouvement, appareil déplacé entre deux photos : raccords visibles possibles.
- Un seul objectif par sphère ; pas d'images « double fisheye » de caméras 360°, ni de fusion HDR.
- Le mode simple ne gère pas les fisheyes : utilisez le mode sphérique.

## Code

| Classe | Rôle |
|---|---|
| `Launcher`, `PanoApp`, `MainView`, `MainController` | Démarrage, interface, tâches de fond |
| `PanoramaStitcher` | Panorama simple (`Stitcher` d'OpenCV) et recadrage |
| `SphereStitcher` | Enchaînement des étapes d'une sphère |
| `AlignementSpherique` | Points SIFT, choix de l'optique, rotations, ajustement global |
| `Objectif`, `Projection`, `Rotation` | Modèle optique et géométrie |
| `Exposition` | Gains par photo et vignettage |
| `RenduSpherique` | Projection équirectangulaire et fusion multi-bandes |
| `CarteGraphique` | Détection et activation d'OpenCL |
| `ImageService`, `Photo` | Lecture, écriture, métadonnées 360°, miniatures |
