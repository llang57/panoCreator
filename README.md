<img src="icone/PanoCreator.png" width="96" alt="">

# Pano Creator

*[Read in English](README.en.md)*

Logiciel d'assemblage de photographies panoramiques : panoramas simples et photos
sphériques 360° × 180°, avec calage entièrement automatique.

![Photo sphérique 360° assemblée à partir de 38 photos](docs/captures/sphere.jpg)

## Télécharger

GitHub construit les exécutables pour chaque système, Java compris :

| Système | Fichier |
|---|---|
| Windows 10 et 11 | `windows-installateur.exe`, ou `windows-portable.zip` à décompresser, sans installation |
| Linux x64 | `linux-x64.deb` (Debian, Ubuntu), ou `linux-x64.tar.gz` à décompresser puis lancer `PanoCreator/bin/PanoCreator` |
| Mac Apple Silicon (M1 et suivants), macOS 15 ou plus récent | `macos-apple-silicon.dmg` |
| Mac Intel, macOS 15 ou plus récent | `macos-intel.dmg` |

Ils se trouvent dans [Releases](https://github.com/llang57/panoCreator/releases) pour les versions publiées.
Pour la dernière version de travail, ouvrez une exécution réussie dans
[Actions](https://github.com/llang57/panoCreator/actions/workflows/executables.yml), rubrique « Artifacts »
(compte GitHub nécessaire).

Ces fichiers ne sont pas signés, d'où un avertissement au premier lancement :

- **Windows** : « Informations complémentaires », puis « Exécuter quand même ».
- **macOS** : après un premier essai refusé, Réglages Système > Confidentialité et sécurité > « Ouvrir quand même ».

Pour publier une version, décrivez-la dans `notes/v1.1.0.md`, indiquez son numéro dans `pom.xml`, puis :

    git tag v1.1.0
    git push origin v1.1.0

Modifier ensuite ce fichier de notes sur `main` met à jour la description publiée.

## Lancer depuis les sources

Prérequis : JDK 23 ou plus récent, Maven.

    mvn javafx:run

Hors Windows, ajoutez `-Djavacpp.platform=linux-x86_64`, `macosx-arm64` ou `macosx-x86_64`.
Sur Mac Intel, la lecture des RAW demande aussi `brew install jpeg-turbo jasper`.

## Utiliser

Le programme parle français ou anglais, selon la langue de l'ordinateur ; les [paramètres](#paramètres) permettent de choisir.

Le mode d'emploi illustré s'ouvre dans le programme avec le menu « Aide » ou la touche F1. C'est la page
[docs/aide.html](docs/aide.html), ou [docs/aide-en.html](docs/aide-en.html) en anglais, à tenir à jour avec l'interface.
Le [wiki](https://github.com/llang57/panoCreator/wiki) en reprend le contenu, page par page.

1. Déposez vos photos dans la fenêtre, dans n'importe quel ordre, ou cliquez au milieu pour les choisir.
2. Le type d'image (panorama ou photo 360°) est reconnu, et l'aperçu se calcule tout seul. Les photos non raccordées sont signalées.
3. Cliquez sur « Enregistrer le panorama… », réglez au besoin le fichier : l'assemblage est refait en pleine résolution.

Le ruban, sous le menu, donne accès aux outils les plus utiles ; chacun s'explique quand la souris passe dessus. Le menu contient les
mêmes commandes et les autres. Dans une fenêtre étroite, les flèches au bout du ruban montrent la suite.

![Panorama simple assemblé à partir de cinq photos](docs/captures/panorama-simple.jpg)

La molette agrandit l'aperçu sous la souris, jusqu'à voir ses pixels ; faites glisser pour vous déplacer. Le zoom ne change
pas l'image enregistrée.

Décochez la case d'une vignette pour refaire le panorama sans cette photo, puis cochez-la pour la reprendre. Ses points et ses masques
sont conservés, contrairement à la croix, qui la retire.

Conseils de prise de vue : pivotez sur place, gardez de préférence le même zoom et environ
un tiers de zone commune entre deux photos.

En mode « Panorama simple », les photos prises au fisheye sont reconnues et redressées
automatiquement.

## Documents, cartes et murs

Une affiche, un plan ou une fresque se photographie en se déplaçant devant, et non en pivotant. Ce cas est reconnu à partir de trois
photos quand il est net ; sinon, choisissez « Document ou mur, à plat ». Chaque photo est redressée, l'image finale est
vue de face. La surface doit être vraiment plate, et les photos se chevaucher d'un tiers. L'orientation, les projections, les masques
et la visionneuse ne concernent pas ce mode.

## Petits trous

Une fente laissée entre les photos (moins de 2° de large dans une sphère) est bouchée en prolongeant ce qui l'entoure, et le
programme le signale. Un trou plus grand reste noir : il manque une photo.

## Regarder un panorama

« Visualiser le résultat » (F5), dans le menu Fichier, montre le panorama en cours de l'intérieur, sans attendre
l'enregistrement. « Visualiser un panorama enregistré… » ouvre un fichier : sa place dans la sphère est lue dans ses
métadonnées GPano. À défaut, une image deux fois plus large que haute est prise pour une sphère complète, et une autre
est supposée couvrir 50° de haut.

![Une salle vue de l'intérieur dans la visionneuse](docs/captures/visionneuse.jpg)

## Choisir le centre et l'orientation

Les outils à la souris se trouvent dans le ruban, les réglages fins sous l'aperçu, dans les deux modes. L'enregistrement reprend l'image affichée.

![Le portail placé au centre, avec les traits de repère](docs/captures/centre.jpg)

- **Choisir le centre** : activez ce bouton, puis cliquez dans l'image sur le point à placer au centre.
  Avec « Garder l'horizon droit », le point est centré en largeur seulement. Sans cette option, il l'est
  aussi en hauteur, mais l'horizon se courbe.
- **Redresser** : ↺ et ↻ penchent l'image, ▲ et ▼ la font monter ou descendre. La liste voisine
  règle l'angle de chaque clic, de 0,2° à 90°. Pendant le choix du centre, deux traits repèrent le
  milieu de l'image et aident à juger l'horizon.
- **Redresser les murs** : activez ce bouton, puis tracez une ligne du haut en bas d'un mur, d'une porte ou d'un poteau. Il est remis
  d'aplomb. Une seconde ligne, loin de la première, règle aussi l'inclinaison en avant ou en arrière. L'horizon redevient droit.
- **Tourner à la souris** : activez ce bouton, puis faites glisser l'image, qui suit le geste. En largeur, il change le
  centre ; en hauteur, il monte ou descend l'image ; avec le bouton droit ou Maj, il la penche. Une planète tourne sur
  elle-même. Relâchez pour refaire l'aperçu.
- **Orientation automatique** annule tous ces réglages.

En panorama simple, l'image est découpée symétriquement autour du centre choisi : un point proche d'un
bord donne donc une image plus étroite. L'orientation est conservée si vous ajoutez des photos.

## Annuler et rétablir

Le menu « Édition » (Ctrl+Z et Ctrl+Y) revient sur les cinquante derniers changements : photos ajoutées ou retirées, centre,
photos écartées, projection, tons, couleurs, points, masques, objectif, retouches. L'historique repart de zéro à l'ouverture d'un projet.

## Choisir la projection

La liste « Projection », en haut à droite, règle la façon de mettre la vue à plat. Son contenu dépend du type d'image.

| Panorama | Usage |
|---|---|
| Sphérique | Par défaut, convient à tous les panoramas |
| Cylindrique | Garde leur hauteur aux bâtiments ; 360° de large, 120° de haut au plus |
| Panini | Aspect naturel pour une rue ou une pièce ; 220° de large au plus |
| Plane | Les lignes droites restent droites ; 130° au plus, moins de 100° conseillés |

| Photo sphérique | Usage |
|---|---|
| Image 360° | Équirectangulaire, la seule que lisent les visionneuses |
| Petite planète | Le sol au milieu, le ciel autour ; « Choisir le centre » la fait tourner |
| Planète inversée | Le ciel au milieu, le sol autour |

![Un panorama en projection plane, aux lignes droites](docs/captures/projection-plane.jpg)

![Une photo sphérique en petite planète](docs/captures/petite-planete.jpg)

Un curseur règle les projections qui s'y prêtent ; un double-clic le remet à sa valeur de départ.

| Projection | Curseur |
|---|---|
| Cylindrique, plane | Largeur de la vue : de 40° à 360° ou 150°, sans dépasser ce que montrent les photos |
| Panini | Effet, de 0 (projection plane) à 200 % ; 100 % est la forme classique |
| Petite planète, planète inversée | Part de l'image qu'occupe la planète ou le ciel, de 15 à 90 % |

Si la projection ne peut pas tout montrer, le programme indique la part coupée. Seules les projections « Sphérique » et
« Image 360° » portent les métadonnées GPano : une visionneuse déformerait les autres.
« Visualiser le résultat » montre toujours la vue de l'intérieur, quelle que soit la projection choisie.

## Régler les couleurs

« Couleurs… », dans le menu Options, règle la luminosité, le contraste, la chaleur et la saturation de l'image finie. L'aperçu suit
les curseurs sans recalcul, et tout ce qui est enregistré en tient compte : image, faces de cube, page web. Seul le sol extrait pour
être retouché garde ses couleurs d'origine, puisqu'il est ensuite remis dans le panorama.

## Effacer un passant : les masques

« Masques… », dans le menu Options, sert dans les deux modes. Choisissez une photo, puis peignez dessus :

- **Effacer** (rouge) : cet endroit de la photo n'est plus utilisé, une voisine le montre à la place ;
- **Garder** (vert) : c'est cette photo qui montre cet endroit, et pas une autre ;
- **Gomme** : enlève le rouge ou le vert.

La molette agrandit la photo et affine donc le trait, le bouton droit la déplace, Ctrl+Z annule le dernier trait. L'aperçu
suit chaque trait, sans recaler les photos.

![Un passant peint en rouge sur une photo](docs/captures/masques.jpg)

Effacer demande qu'une autre photo montre le même endroit sans l'objet. Sinon il reste dans l'image, et le programme le
signale. Les expositions d'une même vue ne forment qu'une image : peindre sur l'une vaut pour toutes.

## Effacer un défaut sans autre logiciel

« Effacer un défaut… », dans le menu Options, recouvre un petit défaut (câble, tache, reflet, trépied) avec un endroit voisin :

- entourez-le avec la souris : le programme cherche l'endroit qui ressemble le plus à son pourtour, le recopie et accorde les couleurs ;
- quatre curseurs ajustent le morceau copié, et l'image suit : largeur et hauteur (de 50 à 200 %), rotation (jusqu'à 90° de chaque côté)
  et trapèze (plus large en haut ou en bas), pour suivre des lattes, un carrelage ou une corniche qui fuient ;
- « Copier un autre endroit » essaie l'endroit suivant, un clic dans l'image choisit soi-même l'endroit à copier ;
- « Retirer la dernière retouche » et Ctrl+Z reviennent en arrière, « Terminer » referme l'outil.

![Le lustre du milieu effacé, remplacé par le plafond voisin](docs/captures/defaut.jpg)

Le défaut est entouré en jaune, l'endroit copié en pointillé bleu. Le résultat est très bon sur un parquet, un ciel, une pelouse ou un
mur, moins sur un décor chargé : quand une autre photo montre l'endroit sans l'objet, un masque reste préférable. Les retouches suivent
l'orientation et la projection, servent à l'enregistrement et sont gardées dans le projet. Une zone ne dépasse pas 80° de large, et l'outil n'est
pas proposé pour les documents et les surfaces plates.

## Retoucher le nadir

Le nadir est ce qui se trouve sous l'appareil. Pour y effacer un trépied dans un logiciel de retouche, « Retouche du nadir », dans le
ruban et le menu Options, propose :

- **Extraire le nadir…** : enregistre le sol vu d'en haut, à plat, comme une photo ordinaire (90° de champ) ;
- **Remettre le nadir retouché…** : replace l'image dans le panorama, ses bords fondus. Gardez-la carrée et entière ;
  sa taille peut changer ;
- **Retirer la retouche**.

La retouche reste sur le sol si vous changez ensuite l'orientation, et sert aussi à l'enregistrement. Le projet garde l'endroit
où se trouve l'image retouchée, pas l'image : ne la supprimez pas.

## Reprendre plus tard : le projet

« Enregistrer le projet » (Ctrl+Maj+S), dans le menu Fichier, écrit un petit fichier `.pano` avec la liste des photos, les
points, les masques, le centre, la projection, l'objectif indiqué et les autres réglages. « Ouvrir un projet… »
(Ctrl+Maj+O), ou le dépôt du fichier dans la fenêtre, les rétablit.

Les photos n'y sont pas : gardez-les. Le projet les retrouve si vous déplacez l'ensemble, ou si elles sont à côté de lui.
S'il en manque, elles sont nommées, et le fichier du projet n'est pas remplacé sans vous demander son nom. À la fermeture, le
programme propose d'enregistrer un travail fait à la main.

### Reprendre les réglages d'un autre projet

Avec une tête panoramique, les photos se suivent toujours dans les mêmes directions. Réussissez un panorama, enregistrez son projet, puis
importez la série suivante et choisissez Fichier > « Reprendre les réglages d'un projet… ». Type d'image, projection, centre, tons, couleurs,
objectif et enregistrement sont repris. Si les deux séries comptent autant de photos :

- une photo sans détail (ciel, plafond uni) que rien ne raccorde est placée comme dans le projet choisi. Il faut pour cela que les
  photos raccordées confirment, à quelques degrés près, que les deux séries suivent les mêmes directions ;
- les masques peuvent être repris aussi, ce qui est utile pour un trépied, toujours au même endroit des photos.

Points, retouches et photos écartées ne sont pas repris : ils tiennent au contenu des images. « Annuler » ramène les réglages d'avant.
Le traitement par lots propose la même chose pour tous ses dossiers.

## Enregistrer

« Enregistrer le panorama… » ouvre une fenêtre qui règle le fichier, puis demande son nom :

- **Limites** : tirez les bords du cadre sur l'image, ou indiquez la part à couper de chaque côté, en %.
- **Type** : JPEG, TIFF ou PNG.
- **Compression** : qualité du JPEG, de 50 à 100 ; pour le TIFF (aucune, LZW, Deflate) et le PNG, sans perte.
- **16 bits par couleur**, en TIFF et en PNG, si une photo a plus de 8 bits.
- **Garder la date, l'appareil et le lieu des photos** : reporte dans le fichier ce que les photos ont en commun (EXIF).
  Décochez pour ne pas publier un lieu. Une page web n'en contient jamais.
- **Taille** : réelle, 8192, 3840 ou 1920 pixels pour le plus grand côté, ou largeur au choix. Jamais d'agrandissement.

![La fenêtre d'enregistrement](docs/captures/enregistrement.jpg)

Les choix sont gardés jusqu'à la fermeture du logiciel, et dans le projet, sauf les limites, propres à chaque image. Une photo 360° découpée
ou réduite garde des métadonnées GPano exactes.

### Images gigapixel

Photographiez en plusieurs rangées au téléobjectif, d'un même point, avec un bon tiers de recouvrement ; jusqu'à 1000 photos. L'image garde
la finesse des photos, et seule la partie photographiée est calculée. Quand elle dépasse ce que la mémoire de l'ordinateur permet de traiter d'un coup, la
fenêtre d'enregistrement propose la taille **Gigapixel : tous les détails des photos** : l'image est calculée par morceaux, écrits au fur et à mesure sur le disque.

- Des photos prises en **n colonnes et m lignes** régulières sont reconnues toutes seules, quels que soient l'ordre et le coin de départ : une photo de ciel
  sans détail est alors posée à sa place. Vous pouvez aussi l'indiquer dans Options > « Photos prises en grille… » : seules les photos voisines sont
  comparées, ce qui est plus rapide et évite les confusions, par exemple entre les fenêtres d'une façade. Une grille fausse est signalée et ignorée.
  Gardez les photos dans l'ordre de prise de vue ; décochez une photo ratée au lieu de la retirer, sa place reste ainsi comptée.
- Choisissez le TIFF, qui n'a pas de limite de taille ; au-delà de 4 Go, il devient un BigTIFF, à ouvrir avec un logiciel qui le connaît.
- Un JPEG s'arrête à 65 500 pixels de côté et environ 2 milliards de pixels : l'image est réduite si nécessaire, et le programme le dit.
- « Arrêter », en bas de la fenêtre, interrompt l'enregistrement.
- La petite planète garde la taille ordinaire.

## Publier en page web

« Publier en page web… », dans le menu Fichier, crée un seul fichier `.html` qui montre le panorama de l'intérieur dans un
navigateur, sur ordinateur ou téléphone. L'image est dedans, réduite à 8192 pixels de large au plus : rien d'autre à
copier, et la page n'appelle aucun site extérieur. Ouvrez-la d'un double-clic ou déposez-la sur votre site.

« Publier avec tous les détails (gigapixel)… » montre au contraire l'image à plat, à explorer en zoomant jusqu'au moindre détail. Elle est
découpée en petites images, dans un dossier placé à côté de la page, et le navigateur ne charge que celles qu'il montre. Copiez toujours la page et son
dossier ensemble. Les limites choisies dans la fenêtre d'enregistrement s'appliquent.

## Exporter en faces de cube

Pour un logiciel de visite virtuelle qui le demande, « Exporter en faces de cube… », dans le menu Fichier, découpe une photo sphérique
en six images carrées, dans l'orientation affichée. Vous donnez un nom, par exemple `salon.jpg` ; le programme ajoute à chacune :

| `_f` | `_b` | `_r` | `_l` | `_u` | `_d` |
|---|---|---|---|---|---|
| devant | derrière | droite | gauche | haut | bas |

Le bas de la face `_u` et le haut de la face `_d` touchent la face avant. JPEG, TIFF ou PNG. Aucun fichier n'est remplacé.

## Traiter plusieurs panoramas d'un coup

« Traitement par lots… », dans le menu Fichier, assemble une liste de panoramas sans intervention :

- un **dossier** de photos donne un panorama entièrement automatique ; un dossier qui contient des sous-dossiers en donne
  un par sous-dossier ;
- un **projet** `.pano` garde ses réglages, y compris ceux de l'enregistrement.

« Reprendre ceux d'un projet… » applique aux dossiers les réglages d'un panorama déjà réussi, avec ses masques si vous le demandez.

Le résultat est écrit à côté du dossier ou du projet, sous le même nom, sans jamais remplacer un fichier. Un échec est
expliqué dans la liste et n'arrête pas les suivants.

![Deux dossiers assemblés, un troisième refusé](docs/captures/lots.jpg)

## Photos sphériques 360°

Ce mode est choisi automatiquement si les photos raccordées couvrent au moins 70 % de la sphère ; sinon,
choisissez « Photo sphérique 360° ». Le logiciel retrouve seul l'orientation de chaque photo,
le type d'optique (classique, fisheye plein format ou circulaire), la focale et la distorsion.
Il harmonise l'exposition et le vignettage, met l'horizon à niveau, puis produit un JPEG 2:1
portant les métadonnées reconnues par les visionneuses 360°.

Prises de vue indicatives, en pivotant toujours autour de l'objectif :

| Optique | Photos |
|---|---|
| Classique, environ 65° de champ | 3 rangées de 12 (horizon, +45°, -45°), plus zénith et nadir |
| Fisheye plein format (180° en diagonale) | 6 autour, plus zénith et nadir |
| Fisheye circulaire (180° et plus) | 4 autour, plus zénith |

### Plusieurs objectifs

Vous pouvez mélanger des objectifs ou des zooms différents, par exemple une sphère au fisheye et
quelques vues au téléobjectif pour un détail. Les photos sont regroupées d'après leurs métadonnées (appareil, objectif,
focale). Si elles manquent, le logiciel tente de reconnaître seul les photos prises autrement ; c'est
moins sûr, surtout pour des zooms proches ou des vues peu détaillées. Vérifiez alors l'aperçu.

### Objectif et focale

Le champ de chaque photo est d'abord estimé d'après son EXIF : focale équivalente 24×36, sinon focale et taille du
capteur ; un fisheye est reconnu à son nom. Cette estimation oriente la recherche, mais les photos ont le dernier mot :
un EXIF devenu faux, par exemple après un recadrage, est ignoré.

Si l'EXIF n'indique pas la focale, une fenêtre demande une fois par objectif s'il est classique ou fisheye, sa focale et
le capteur. Répondre est facultatif et l'aperçu se calcule sans attendre. La réponse, modifiable par
« Objectif des photos… » dans le menu Options, est suivie à la lettre ; elle est gardée dans le projet. Elle
est surtout utile quand une seule photo a été prise avec un objectif donné.

### Caméras 360° à deux objectifs

Déposez directement le fichier « double fisheye » (deux disques côte à côte, y compris `.insp`) :
ses deux moitiés sont reconnues, calées et assemblées. Une image 360° déjà assemblée par la caméra
n'a pas besoin de ce logiciel.

Si le panorama est penché ou couché, parce que le capteur est monté tourné dans l'appareil, utilisez
« Redresser » sous l'aperçu, le plus souvent avec un angle de 90°.

### Expositions multiples (HDR)

Si une même vue existe en plusieurs expositions (bracketing), déposez toutes les photos : elles sont
regroupées et fusionnées automatiquement, dans les deux modes. L'exposition médiane sert de
référence ; les photos claires apportent le détail des ombres, les sombres celui des fenêtres et du ciel.
Le résultat est une image ordinaire, directement affichable, et non un fichier HDR.

Trois curseurs apparaissent alors sous l'aperçu : tons foncés, moyens et clairs. Vers la gauche, ces
tons sont repris de la photo la plus sombre ; vers la droite, de la plus claire. Par exemple, baissez
les tons clairs pour retrouver le détail d'une fenêtre, montez les foncés pour déboucher les ombres.
Le réglage vaut pour tout le panorama et s'applique aussi à l'enregistrement.

![Réglage des tons d'une sphère en trois expositions](docs/captures/hdr.jpg)

### Points de contrôle

La fenêtre « Points de contrôle… », dans le menu Options, sert dans les deux modes : raccorder une photo à la main, et vérifier les
points qui relient les photos.

#### Photos non placées

Une photo sans détail net (plafond, ciel, mur uni) peut ne pas être raccordée automatiquement.
Deux moyens de la placer :

- **Il reste quelque chose à viser** : choisissez la photo à gauche, une voisine déjà placée à
  droite, puis cliquez sur un détail d'un côté. Le programme propose le même de l'autre côté, à confirmer par
  « Ajouter ce point » ou à corriger d'un clic. Une loupe suit la souris. Deux points suffisent, trois ou quatre
  bien écartés sont préférables. Molette pour zoomer, glisser pour se déplacer.
- **La photo est totalement unie** (photo sphérique seulement) : indiquez son azimut (0° au centre du panorama), son élévation
  (90° au zénith, -90° au sol) et son roulis, puis « Placer la photo de gauche ».

![Un détail choisi à gauche et retrouvé à droite](docs/captures/points-de-controle.jpg)

La position proposée vient du calage si les deux photos sont placées, sinon des points déjà posés entre elles (au moins un) ;
elle est affinée en comparant les pixels. Le message distingue un détail retrouvé d'une position approximative.

Les pastilles de couleur sont les points trouvés par le programme et retenus pour le calage, 40 au plus par paire, répartis
sur la zone commune. Survolez-en une pour voir sa jumelle et leur écart. Placez vos points là où il n'y en a pas.

#### Liste des points et qualité

Le tableau donne tous les points, ceux du programme et les vôtres, pour les deux photos choisies ou pour toutes. Un clic sur un titre
de colonne le trie ; les plus grands écarts sont en tête au départ. Choisir une ligne montre le point sur ses deux photos, sous les loupes.

![La liste des points, triée du pire au meilleur](docs/captures/liste-points.jpg)

| Qualité | Point du programme | Point à la main |
|---|---|---|
| Bonne | écart de 0,05 % au plus du grand côté de la photo | 0,25 % au plus |
| Moyenne | 0,15 % au plus | 1 % au plus |
| Mauvaise | au-delà | au-delà : souvent un clic au mauvais endroit |

- **Supprimer la sélection** (touche Suppr ; Ctrl ou Maj pour choisir plusieurs lignes), puis « Appliquer ».
- **Supprimer les mauvais** retire d'un coup les mauvais points de la liste affichée et recalcule. Le nouveau calage peut en révéler
  quelques autres. Les points sont gardés entre deux photos qui en auraient trop peu ensuite pour se raccorder.
- **Rétablir les points supprimés** rend au programme les siens. Ctrl+Z, dans la fenêtre principale, annule aussi une suppression.

« Appliquer » recalcule l'aperçu et l'écart de chaque point. Il faut qu'au moins deux photos se raccordent
automatiquement, pour déterminer l'objectif. Les points, ajoutés ou supprimés, sont gardés dans le projet.

## Carte graphique

Si une carte compatible OpenCL (NVIDIA, AMD, Intel) est détectée, elle accélère la comparaison
des photos pour les sphères et les panoramas réglables. Décochez-la dans les paramètres pour tout calculer
sur le processeur ; le résultat est équivalent.

## Paramètres

« Paramètres… », dans le menu Options ou par la roue dentée en haut à droite (Ctrl+virgule), règle le programme lui-même :

- **Langue** : français, anglais, ou comme l'ordinateur (le choix de départ ; anglais s'il n'est pas en français). La fenêtre change
  aussitôt, ou au prochain démarrage si des photos sont ouvertes.
- **Couleurs des fenêtres** : claires, sombres, ou comme l'ordinateur (le choix de départ). Le changement est immédiat.
- **Utiliser la carte graphique**.
- **Afficher « À propos » au démarrage**.

Ces choix restent d'une fois sur l'autre et ne font pas partie des projets.

![La fenêtre principale en thème sombre](docs/captures/theme-sombre.jpg)

## Formats de fichiers

| Lecture | Précision |
|---|---|
| JPEG, BMP, WebP, INSP | 8 bits par couleur |
| HEIC, HEIF, HIF (iPhone, Android, Sony récents) | 8 ou 10 bits |
| PNG | 8 ou 16 bits |
| TIFF | 8, 12, 16 bits, ou 32 bits à virgule |
| RAW : CR2, CR3, CRW, NEF, NRW, ARW, SR2, SRF, DNG, RAF, ORF, RW2, RWL, PEF, SRW, 3FR, ERF, KDC, MRW, IIQ | 16 bits |

L'enregistrement se fait en JPEG, TIFF ou PNG. Si au moins une photo a plus de 8 bits, le TIFF et le
PNG sont écrits par défaut en 16 bits, à choisir pour retoucher ensuite. Seul le JPEG porte les métadonnées 360°.

Le JPEG indique aussi son champ visuel, même pour un panorama partiel : en clair dans la description EXIF
(« Champ visuel : 203.2 x 48.9 degres », toujours en français), et en XMP « GPano » (projection équirectangulaire, taille de la sphère
complète et place de l'image dedans), que lisent les visionneuses 360° et les logiciels de visite virtuelle.

Les RAW sont développés de façon neutre, avec la balance des blancs de l'appareil et les mêmes réglages
pour toutes les photos. Le rendu diffère donc du JPEG de l'appareil. Si une vue existe en RAW et en
JPEG ou HEIC de même nom, déposés ensemble, seul le RAW est utilisé.

Les HEIC sont remis dans le bon sens et leurs couleurs Display P3 (iPhone) converties en sRVB. Seule
l'image principale est lue : ni la vidéo d'une Live Photo, ni la carte de profondeur, ni le supplément
HDR. Les HIF enregistrés en HDR (HLG ou PQ) s'ouvrent, mais paraissent ternes.

Les JPEG, PNG, TIFF et WebP qui portent un autre profil de couleur (Adobe RGB, Display P3…) sont eux aussi convertis en sRVB.

Non pris en charge : AVIF, RAW des appareils sortis après 2023 environ (limite de la version de LibRaw
disponible) et DNG compressés avec perte. Les photos ignorées sont toujours signalées.

## Créer un exécutable Windows sur son poste

    mvn package
    jpackage --type app-image --name PanoCreator --icon icone/PanoCreator.ico --input target/app --main-jar pano-creator.jar --main-class pano.Launcher --java-options "--enable-native-access=ALL-UNNAMED" --java-options "--sun-misc-unsafe-memory-access=allow" --dest target/dist

Le programme se trouve dans `target/dist/PanoCreator/PanoCreator.exe`. Copiez le dossier
entier pour l'installer ailleurs ; Java n'est pas nécessaire sur l'autre poste.

## Limites

- Les raccords contournent les objets proches ou en mouvement quand une photo voisine montre le
  même endroit sans eux ; les masques permettent de l'imposer. Un appareil déplacé entre deux photos peut laisser des décalages visibles.
- Les deux objectifs d'une caméra 360° sont séparés de quelques centimètres : un objet à moins d'un
  mètre environ, placé sur le raccord, peut rester dédoublé ou coupé.
- Expositions multiples : un objet qui bouge entre deux expositions peut laisser une trace fantôme.
  Une photo presque entièrement blanche ou noire peut être écartée, ce qui est signalé.
- Images gigapixel : une photo de ciel uni, sans rien de commun avec ses voisines, ne peut être placée que si les photos forment une grille régulière.
- Chaque objectif doit avoir des photos riches en détails communs avec les autres pour être bien mesuré.

## Code

Les textes de l'interface sont écrits en français dans le code, et traduits par `src/main/resources/pano/anglais.txt`.

La [documentation détaillée du code](https://llang57.github.io/panoCreator/) (Javadoc) est publiée à chaque modification de `main` ; `mvn javadoc:javadoc` l'écrit sur votre poste,
dans `target/reports/apidocs`. Le wiki est refait en même temps, à partir du mode d'emploi et du dossier `wiki`.

| Classe | Rôle |
|---|---|
| `Launcher`, `PanoApp`, `MainView`, `MainController` | Démarrage, interface, tâches de fond |
| `Langue` | Langue du programme et traduction de ses textes |
| `Icone` | Icône des fenêtres |
| `Ruban` | Boutons sous le menu, reliés à ses commandes, et leurs icônes |
| `Assemblage` | Calcul de l'aperçu et des fichiers à partir des choix de l'utilisateur, sans interface |
| `Couleurs`, `FenetreCouleurs` | Luminosité, contraste, chaleur et saturation de l'image finie |
| `Historique` | Étapes à annuler et à rétablir |
| `Lots`, `FenetreLots` | Traitement par lots : choix des panoramas, noms des fichiers, fenêtre |
| `PageWeb` | Page web autonome (`resources/pano/page.html`) |
| `Tuiles` | Page web qui ne charge que ce qu'elle montre (`resources/pano/page-tuiles.html`) et ses petites images |
| `Grille`, `FenetreGrille` | Photos prises en lignes et en colonnes : voisines à comparer, place des photos sans détail |
| `Fenetre` | Partie calculée d'une image trop grande pour l'être en entier |
| `GrandeImage` | Image calculée par morceaux, sans tenir en mémoire |
| `Ecrivain` | Fichiers TIFF, BigTIFF, PNG et JPEG écrits au fur et à mesure |
| `Tampon` | Défaut entouré, recouvert par un endroit voisin |
| `Gabarit` | Photos sans raccord placées comme dans un projet déjà réussi |
| `Retouche` | Sol extrait à plat, puis remis dans la sphère |
| `PanoramaStitcher` | Panorama simple (`Stitcher` d'OpenCV) et recadrage |
| `MosaiquePlate` | Surfaces plates : perspectives, ajustement global et rendu |
| `Bouchage` | Fentes laissées entre les photos |
| `SphereStitcher` | Enchaînement des étapes d'une sphère |
| `AlignementSpherique` | Points SIFT, choix de l'optique, rotations, ajustement global |
| `Objectif`, `Projection`, `Rotation` | Modèle optique et géométrie |
| `IndiceObjectif`, `FenetreObjectifs` | Type et focale présumés d'après l'EXIF ou la réponse de l'utilisateur |
| `FenetreVisionneuse`, `VuePanorama`, `Panorama` | Visionneuse : fenêtre, navigation, projection |
| `Champ` | Champ visuel et place d'une image dans la sphère complète |
| `Theme` | Couleurs claires ou sombres de toutes les fenêtres, barre de titre de Windows comprise |
| `Parametres`, `FenetreParametres` | Préférences du programme, gardées d'une fois sur l'autre |
| `APropos` | Version, page du projet et logiciels utilisés ; affichée au démarrage |
| `FenetreAide` | Fenêtre du mode d'emploi (`docs/aide.html` et `docs/aide-en.html`, embarqués à la construction) |
| `FenetrePoints`, `PointControle`, `Position` | Raccord manuel des photos, liste des points et de leur qualité |
| `Masque`, `FenetreMasques`, `VueMasque` | Zones à effacer ou à garder, peintes sur les photos |
| `Projet` | Fichier `.pano` : photos et choix de l'utilisateur |
| `Report` | Position, sur une photo, d'un détail désigné sur une autre |
| `VueZoom`, `VueApercu` | Image zoomable, avec repères et loupe ; aperçu de la fenêtre principale |
| `Cadrage` | Centre et orientation choisis pour l'image de sortie |
| `Pivot` | Rotation de l'aperçu sous la souris, avant de refaire l'image |
| `Exposition` | Gains par photo et vignettage |
| `Coutures`, `CoupeMinimale` | Tracé des raccords qui contourne les objets |
| `FusionExpositions`, `Tons` | Regroupement et fusion des expositions d'une même vue, dosage des tons |
| `RenduSpherique` | Projection équirectangulaire et fusion multi-bandes |
| `ProjectionSortie`, `MiseAPlat` | Projections proposées et leur réglage ; conversion du rendu équirectangulaire |
| `Enregistrement`, `FenetreEnregistrement`, `VueCadre` | Limites, format, compression et taille du fichier |
| `Reperage` | Report des limites de l'aperçu sur l'image finale du `Stitcher` |
| `CarteGraphique` | Détection et activation d'OpenCL |
| `BibliothequesNatives` | Chargement d'OpenCV, LibRaw et FFmpeg selon le système ; contrôle par `PanoCreator --verifier` |
| `LecteurRaw` | Développement des RAW (LibRaw) |
| `LecteurHeic` | Lecture des HEIC et HIF (FFmpeg) |
| `Prise` | Date, appareil et lieu : lecture dans les photos, écriture dans le résultat |
| `ProfilCouleur` | Conversion des photos en sRVB d'après leur profil |
| `ImageService`, `Photo` | Lecture, écriture, métadonnées 360°, miniatures |

## Licence

PanoCreator est distribué sous [licence MIT](LICENSE). Les bibliothèques qu'il embarque gardent leur propre licence.

## Crédits

Les captures d'écran utilisent des vues extraites du panorama
[Old Hall](https://polyhaven.com/a/old_hall) de Sergej Majboroda, publié par Poly Haven sous licence CC0.

Les icônes du ruban viennent de [Material Design](https://github.com/google/material-design-icons), de Google, sous licence Apache 2.0,
comme celles d'editeurPanovisu. Trois ont été dessinées dans le même style.
