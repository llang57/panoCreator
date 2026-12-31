# PanoCreator

Application JavaFX d'assemblage de panoramas et de photos sphériques 360°, destinée à remplacer Hugin pour
des utilisateurs non techniques. L'automatique passe avant les réglages ; tout message affiché doit être
compréhensible sans vocabulaire technique.

Le mode d'emploi, les formats, les limites et le rôle de chaque classe sont dans [README.md](README.md) : le tenir
à jour avec le code, ainsi que sa traduction [README.en.md](README.en.md).

## Conventions

- Code, commentaires, interface, commits et documentation en français. Identifiants français sans accent.
- Un seul paquet, `pano`, classes non publiques sauf `Launcher` et `PanoApp`. Pas de framework ni de FXML.
- `MainView` ne contient aucune logique ; `MainController` relie la vue aux services.
- `Assemblage` fait tout le calcul à partir d'une `Demande` (un `Projet` et ses photos), sans toucher à l'interface : la fenêtre et
  le traitement par lots passent par lui. Aucun calcul dans `MainController`.
- Les commentaires expliquent pourquoi, pas quoi. Toute classe et toute méthode non privée ont leur Javadoc, en une phrase si possible ; pas les
  boutons ni les icônes. Une référence `{@link}` morte fait échouer `mvn javadoc:javadoc`.
- `docs/aide.html` est le mode d'emploi affiché par le programme : le tenir à jour, avec `docs/captures`, comme le README. Même chose pour la
  version anglaise, `docs/aide-en.html` et `docs/captures/en`.
- Tout texte affiché passe par `Langue.t("…")`, en français dans le code, avec sa traduction dans `resources/pano/anglais.txt` (la phrase,
  sa traduction, une ligne vide). `LangueTest` signale les oublis et les traductions devenues inutiles.

## Commandes

    mvn javafx:run                          # lancer
    mvn test                                # tous les tests (ouvre une fenêtre JavaFX)
    mvn test -Dtest=FormatsTest             # une classe
    mvn test -Dtest=SphereStitcherTest#placeLePointChoisiAuCentre
    mvn javadoc:javadoc                     # documentation du code dans target/reports/apidocs
    mvn package                             # jars réunis dans target/app, prêts pour jpackage

Hors Windows, ajouter `-Djavacpp.platform=linux-x86_64`, `macosx-arm64` ou `macosx-x86_64`.
La commande `jpackage` est dans le README. `PanoCreator --verifier` contrôle le chargement des bibliothèques natives.

## Trois moteurs d'assemblage

- `PanoramaStitcher` : le `Stitcher` d'OpenCV, pour les panoramas simples ordinaires. 8 bits, orientation imposée.
- `SphereStitcher` : moteur maison. `AlignementSpherique` → `Exposition` → `Coutures` → `RenduSpherique`.
  Sert aux sphères, et aux panoramas simples dès qu'il y a fisheye, objectifs mélangés, expositions multiples,
  plus de 8 bits, orientation ou projection choisie (voir `Assemblage.apercuSimpleSpherique`).
- `MosaiquePlate` : une perspective par photo, pour une surface plate photographiée en se déplaçant (`Type.PLAT`). Essayé à partir de la
  même `Detection` que le panorama ; `Assemblage.nettementPlat` ne le retient seul que si l'accord est bien meilleur.

`SphereStitcher.Calage` ne dépend pas de la résolution : calculé sur les photos réduites pour l'aperçu, il est
réutilisé tel quel à l'export. Aperçu et export doivent toujours donner la même image.

## Géométrie

- Repère : x à droite, **y en bas**, z devant. Rotations 3×3 en `double[9]` par lignes, de l'appareil vers le monde.
- Focale et distances sur la photo exprimées en fraction de son grand côté.
- Le calage de base n'est jamais modifié par l'orientation choisie (`Cadrage`) : `SphereStitcher.orienter` en crée une
  copie tournée. Les placements manuels (`Position`) sont enregistrés dans le repère de base.

- `IndiceObjectif` : un indice tiré de l'EXIF ne donne qu'un avantage à la recherche, une réponse de l'utilisateur la
  restreint. Il va par groupe, dans l'ordre de `MainController.groupes`.

- `MiseAPlat` (une `ProjectionSortie` et son réglage) convertit le rendu équirectangulaire après coup ; coutures, fusion et visionneuse l'ignorent. Le cadre
  et le clic du centre s'expriment dans l'image projetée (`versRendu` revient au rendu).

- `Enregistrement.Limites` : fractions de l'image affichée. Le `Stitcher` recale en pleine taille et ne redonne pas exactement
  le cadrage de l'aperçu ; `Reperage` y reporte les limites. Le moteur maison n'en a pas besoin.

- `Masque` : fractions de la photo, immuable (comparé par identité dans `reglageAJour`). Agit seulement dans `Coutures`,
  où il rend une photo indisponible ; `SphereStitcher.masquer` refait les raccords sans recaler. Le `Stitcher` l'ignore :
  un masque fait donc passer un panorama simple au moteur maison.
- `Couleurs` : posées en tout dernier (`Assemblage.ecrire`, `exporterCube`, `interieur`). `Apercu.image` reste neutre : le contrôleur colore
  la copie affichée, et c'est `Apercu.image` qui dit si les `Limites` valent encore.
- `Cadrage.aplomb` : chaque mur suivi à la souris donne un plan vertical dans le repère de base ; la liste repart de zéro à tout
  nouveau calage.
- `Retouche` : le sol est repéré dans le repère de base, donc insensible à `Cadrage`. Posée sur le rendu équirectangulaire, avant
  `MiseAPlat`, à l'aperçu comme à l'export.
- `Tampon` : contour et copie dans le repère de base, posés après le sol et avant `MiseAPlat`. L'endroit à copier est cherché une seule
  fois, sur l'aperçu (`Assemblage.rendre`) : l'export reprend celui qui a été trouvé. Égalité sur la clé, l'essai et
  la forme seulement. `Tampon.Forme` déforme le morceau dans le plan tangent, autour de `bas`, figé au premier réglage. `Assemblage.fond` garde
  l'aperçu sans retouche pour suivre les curseurs.
- `Gabarit` : places reprises d'un autre projet (`Projet.selon`), par rang de photo. Ne sert qu'aux photos que rien ne raccorde, après le calage.
- `Pivot` : ne fait que simuler le geste sur un petit rendu ; au relâchement, l'image est refaite avec le `Cadrage` obtenu. Les deux
  doivent coïncider.
- `Historique` : une étape est un `Projet` immuable et ses photos. Les étapes sont notées par `actualiserBoutons`, si
  le projet a changé : un choix absent de `Projet` ne s'annule pas.
- `Ruban` : ses boutons déclenchent les commandes du menu et en suivent l'état ; un nouvel outil s'ajoute dans `MainView.preparerRuban`. Icônes
  Material Design pleines, d'une seule couleur, comme editeurPanovisu. « Nadir » dans l'interface, `sol` dans le code.
- `Theme` : aucune couleur d'interface en dur dans `style.css` ; passer par les variables `-pano-*`, définies là pour le clair et dans `sombre.css`
  pour le sombre. Les fenêtres et les alertes sont habillées toutes seules à leur ouverture. Ce qui se pose sur une photo garde ses couleurs.
- `Parametres` : préférences du programme, à ne pas confondre avec `Projet`. Les tests ont les leurs (`pano.preferences`, dans `pom.xml`).
- `Langue` : traduire au moment d'afficher, jamais dans une constante (la langue change sans redémarrer) ; un libellé d'énumération reste donc
  en français dans la constante. `{0}` pour les valeurs, sans couper une phrase quand c'est évitable ; `"Annuler|renoncer"` distingue deux sens. Nombres à
  virgule par `Langue.decimal`, car le Java embarqué ne connaît pas les formats français. Rien de traduit dans un fichier `.pano`.
- `Icone` : les originaux sont `icone/icone.svg` et `icone/icone-petite.svg` (32 pixels et moins). En cas de changement, refaire les `.ico`, `.icns`
  et `.png` de `icone/` (exécutables) et `resources/pano/icone-*.png` (fenêtres).
- `Fenetre` : partie calculée d'une sphère (ou d'une image à plat) qui n'existe jamais en entier. `Resultat.place` dit laquelle : ne jamais supposer
  qu'un rendu fait tout le tour.
- `GrandeImage` : rend l'image par bandes et par morceaux, avec du contexte autour, aligné sur une grille pour que la fusion soit la même partout. Toute nouvelle
  retouche doit aussi y être posée. `Ecrivain` et `Tuiles` ne demandent que des bandes successives. L'image d'un morceau ne diffère de l'image entière que de
  quelques niveaux, par endroits.
- Au-delà de 40 photos (`AlignementSpherique.GRANDE_SERIE`), seules les paires qui se ressemblent sont comparées finement et l'ajustement n'est repris
  que de temps en temps. En dessous, rien ne change.
- `Grille` : rangs dans la série complète, photos écartées comprises (`Demande.serie`). Reconnue d'après le calage, elle ne place que des photos presque sans détail ;
  indiquée, elle limite aussi les paires comparées, et le calage est refait sans elle si les photos ne la suivent pas.
- `Tuiles` : dossier `nom-images/niveau/rangée_colonne.jpg` ; la page dessine en 2D, car WebGL refuse les images d'un dossier local.
- `PageWeb` : un seul fichier, sans aucune adresse extérieure.
- `Demande` retire les photos écartées (`Projet.exclues`) et ce qui les concerne : dans `Assemblage`, passer par ses méthodes
  `points`, `ecartes` et `positions`, jamais par celles du projet, et numéroter les photos d'après `Demande.photos`.
- Points supprimés (`Projet.ecartes`) : reconnus à une petite tolérance près (`PointControle.memeDetail`), car la carte graphique ou
  un autre système les décalent un peu. Retirés avant le calage par `Detection.sans`.
- `Assemblage.Face` : suffixes et sens des faces de cube communs à editeurPanovisu et aux logiciels de visite ; ne pas les changer.
- `Bouchage` cherche les trous à largeur fixe (2048), pour que l'aperçu et l'export bouchent les mêmes. Le masque du rendu est complété :
  tout nouveau rendu doit passer par lui.
- `Prise` : seul ce qui est commun aux photos est écrit. Jamais dans une page web.
- `Projet` : tout nouveau choix de l'utilisateur doit y être ajouté (`MainController.projet` et `reprendre`). Augmenter
  `VERSION` si un ancien programme lirait mal le fichier, et n'annoncer cette version que si le projet en a besoin (la 2 pour `PLAT`) ; une clé nouvelle doit rester facultative à la lecture.

## Pièges

- **OpenCV et threads** : le réglage OpenCL est propre à chaque thread. Appeler `CarteGraphique.activer` dans celui qui
  calcule.
- **Stitcher et carte graphique** : ne jamais les associer. Une erreur OpenCL y est levée dans un destructeur C++ et
  arrête le programme sans exception Java ; `PanoramaStitcher` coupe donc OpenCL le temps de l'assemblage.
- **Pile** : le `Stitcher` déborde de la pile ordinaire sur Mac Apple Silicon. Le lancer depuis le fil `fond` de
  `MainController` (64 Mo) ; les tests utilisent `-Xss64m`.
- **Linux** : opencv_highgui amène GTK 2, incompatible avec JavaFX. `BibliothequesNatives.sansFenetresOpenCv` l'écarte ;
  le numéro `@.414` qui s'y trouve est à changer avec la version d'OpenCV.
- **Mac Intel** : LibRaw réclame libjpeg et jasper, ajoutées par le workflow et chargées par
  `BibliothequesNatives.dependancesLibRaw`.
- **Mémoire native** : libérer les `Mat` (`try` ou `PointerScope`). Une vue (`new Mat(image, cadre)`) ne doit pas
  survivre à son image : la cloner. `createBuffer` suppose une image continue.
- **Fichiers accentués** : lire et écrire les images par `ImageService`, jamais par `imread` ou `imwrite`.
- **16 bits** : une photo peut être `CV_8UC3` ou `CV_16UC3` ; `ImageService.en8Bits` convertit si nécessaire.
- **FFmpeg** : garder la variante LGPL, sans le suffixe `-gpl`.
- L'avertissement de versions JavaCPP / LibRaw (1.5.14 / 1.5.11) est normal.

## Tests

Les photos de test sont fabriquées par le code, sauf trois petits HEIC dans `src/test/resources/pano`. `FenetreTest`
fait le parcours complet dans la vraie fenêtre : il a révélé l'arrêt du programme sous Linux, ne pas le contourner.

## Publication

- `.github/workflows/executables.yml` : tests et exécutables pour Windows, Linux, Mac Apple Silicon et Mac Intel, à
  chaque modification de `main` (hors `.md`) et sur les branches `ci-*`, à utiliser pour les essais.
- Nouvelle version : écrire `notes/vX.Y.Z.md`, changer la version dans `pom.xml`, puis envoyer l'étiquette `vX.Y.Z`,
  qui publie la Release. Ne le faire que sur demande.
- `.github/workflows/documentation.yml` refait le wiki et la Javadoc (GitHub Pages, https://llang57.github.io/panoCreator/) à chaque modification de `main`. Le wiki vient de `docs/aide*.html` et des pages
  de `wiki/` (accueil, installation), par `wiki/generer.py` : ne rien corriger sur le site, ce serait écrasé. Une nouvelle rubrique de l'aide est à
  ranger dans `PAGES`.
- `.github/workflows/notes.yml` recopie `notes/` dans les Releases publiées.
