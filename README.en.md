<img src="icone/PanoCreator.png" width="96" alt="">

# Pano Creator

*[Lire en français](README.md)*

Software for stitching panoramic photographs: simple panoramas and 360° × 180° spherical photos, with fully automatic
alignment.

![360° spherical photo stitched from 38 photos](docs/captures/en/sphere.jpg)

## Download

GitHub builds the executables for each system, Java included:

| System | File |
|---|---|
| Windows 10 and 11 | `windows-installateur.exe`, or `windows-portable.zip` to unzip, with no installation |
| Linux x64 | `linux-x64.deb` (Debian, Ubuntu), or `linux-x64.tar.gz` to extract, then run `PanoCreator/bin/PanoCreator` |
| Mac Apple Silicon (M1 and later), macOS 15 or later | `macos-apple-silicon.dmg` |
| Mac Intel, macOS 15 or later | `macos-intel.dmg` |

Published versions are in [Releases](https://github.com/llang57/panoCreator/releases).
For the latest working version, open a successful run in
[Actions](https://github.com/llang57/panoCreator/actions/workflows/executables.yml), "Artifacts" section
(a GitHub account is required).

These files are not signed, hence a warning the first time you start the program:

- **Windows**: "More info", then "Run anyway".
- **macOS**: after a first refused attempt, System Settings > Privacy & Security > "Open Anyway".

To publish a version, describe it in `notes/v1.1.0.md`, put its number in `pom.xml`, then:

    git tag v1.1.0
    git push origin v1.1.0

Editing that notes file on `main` afterwards updates the published description.

## Running from source

Requirements: JDK 23 or later, Maven.

    mvn javafx:run

Outside Windows, add `-Djavacpp.platform=linux-x86_64`, `macosx-arm64` or `macosx-x86_64`.
On an Intel Mac, reading RAW files also requires `brew install jpeg-turbo jasper`.

## Using the program

The program speaks English or French, following the language of the computer; the [settings](#settings) let you choose.

The illustrated user guide opens in the program with the "Help" menu or the F1 key. It is the page
[docs/aide-en.html](docs/aide-en.html).
The [wiki](https://github.com/llang57/panoCreator/wiki/Home-English) has the same content, page by page.

1. Drop your photos into the window, in any order, or click in the middle to choose them.
2. The type of image (panorama or 360° photo) is recognised, and the preview is computed by itself. Photos that could not be connected are reported.
3. Click "Save the panorama…" and adjust the file if needed: the stitching is done again at full resolution.

The ribbon, below the menu, gives access to the most useful tools; each one explains itself when the mouse passes over it. The menu contains
the same commands and the others. In a narrow window, the arrows at the end of the ribbon show the rest.

![Simple panorama stitched from five photos](docs/captures/en/panorama-simple.jpg)

The wheel enlarges the preview under the mouse, down to its pixels; drag to move around. Zooming does not change
the saved image.

Untick the box on a thumbnail to make the panorama again without that photo, then tick it to bring it back. Its points and masks
are kept, unlike with the cross, which removes the photo.

Shooting advice: turn on the spot, preferably keep the same zoom, and leave about a third of common area between
two photos.

In "Simple panorama" mode, photos taken with a fisheye are recognised and straightened automatically.

## Documents, maps and walls

A poster, a plan or a mural is photographed by moving along in front of it, not by turning. This case is recognised from three
photos onwards when it is clear-cut; otherwise, choose "Document or wall, flat". Each photo is straightened and the final image is
seen straight on. The surface must be truly flat, and the photos must overlap by a third. Orientation, projections, masks
and the viewer do not apply to this mode.

## Small gaps

A slit left between the photos (less than 2° wide in a sphere) is filled by extending what surrounds it, and the
program says so. A larger hole stays black: a photo is missing.

## Viewing a panorama

"View the result" (F5), in the File menu, shows the current panorama from the inside, without waiting for it to be
saved. "View a saved panorama…" opens a file: its place in the sphere is read from its
GPano metadata. Failing that, an image twice as wide as it is high is taken for a complete sphere, and any other
is assumed to cover 50° in height.

![A room seen from the inside in the viewer](docs/captures/en/visionneuse.jpg)

## Choosing the centre and the orientation

The mouse tools are in the ribbon, the fine adjustments below the preview, in both modes. The saved image is the one displayed.

![The doorway placed at the centre, with the guide lines](docs/captures/en/centre.jpg)

- **Choose centre**: activate this button, then click in the image on the point to place at the centre.
  With "Keep the horizon straight", the point is centred in width only. Without this option, it is
  also centred in height, but the horizon curves.
- **Straighten**: ↺ and ↻ tilt the image, ▲ and ▼ move it up or down. The list next to them
  sets the angle of each click, from 0.2° to 90°. While choosing the centre, two lines mark the
  middle of the image and help to judge the horizon.
- **Straighten walls**: activate this button, then draw a line from top to bottom of a wall, a door or a post. It is made
  upright. A second line, far from the first, also corrects the forward or backward tilt. The horizon becomes straight again.
- **Turn with the mouse**: activate this button, then drag the image, which follows the movement. Sideways, it changes the
  centre; vertically, it moves the image up or down; with the right button or Shift, it tilts it. A planet turns on
  itself. Release to update the preview.
- **Automatic orientation** cancels all these adjustments.

In a simple panorama, the image is cropped symmetrically around the chosen centre: a point close to an
edge therefore gives a narrower image. The orientation is kept if you add photos.

## Undo and redo

The "Edit" menu (Ctrl+Z and Ctrl+Y) goes back over the last fifty changes: photos added or removed, centre,
photos set aside, projection, tones, colours, points, masks, lens, retouches. The history starts afresh when a project is opened.

## Choosing the projection

The "Projection" list, at the top right, sets how the view is flattened. Its contents depend on the type of image.

| Panorama | Use |
|---|---|
| Spherical | Default, suits all panoramas |
| Cylindrical | Buildings keep their height; 360° wide, 120° high at most |
| Panini | Natural look for a street or a room; 220° wide at most |
| Flat | Straight lines stay straight; 130° at most, less than 100° recommended |

| Spherical photo | Use |
|---|---|
| 360° image | Equirectangular, the only one that viewers read |
| Little planet | The ground in the middle, the sky around it; "Choose centre" turns it |
| Inverted planet | The sky in the middle, the ground around it |

![A panorama in flat projection, with straight lines](docs/captures/en/projection-plane.jpg)

![A spherical photo as a little planet](docs/captures/en/petite-planete.jpg)

A slider adjusts the projections that lend themselves to it; a double-click returns it to its initial value.

| Projection | Slider |
|---|---|
| Cylindrical, flat | Width of the view: from 40° to 360° or 150°, without exceeding what the photos show |
| Panini | Effect, from 0 (flat projection) to 200%; 100% is the classic form |
| Little planet, inverted planet | Share of the image taken up by the planet or the sky, from 15 to 90% |

If the projection cannot show everything, the program states how much is cut off. Only the "Spherical" and
"360° image" projections carry GPano metadata: a viewer would distort the others.
"View the result" always shows the view from the inside, whatever projection is chosen.

## Adjusting the colours

"Colours…", in the Options menu, adjusts the brightness, contrast, warmth and saturation of the finished image. The preview follows
the sliders without recalculation, and everything that is saved takes them into account: image, cube faces, web page. Only the ground extracted
for retouching keeps its original colours, since it is then put back into the panorama.

## Erasing a passer-by: masks

"Masks…", in the Options menu, works in both modes. Choose a photo, then paint on it:

- **Erase** (red): this part of the photo is no longer used, a neighbouring photo shows it instead;
- **Keep** (green): this photo shows this part, and no other does;
- **Eraser**: removes the red or the green.

The wheel enlarges the photo and so makes the stroke finer, the right button moves it, Ctrl+Z undoes the last stroke. The preview
follows each stroke, without aligning the photos again.

![A passer-by painted red on a photo](docs/captures/en/masques.jpg)

Erasing requires another photo that shows the same place without the object. Otherwise it stays in the image, and the program
says so. The exposures of the same view form a single image: painting on one applies to all.

## Erasing a blemish without other software

"Erase a blemish…", in the Options menu, covers a small blemish (cable, stain, reflection, tripod) with a nearby area:

- circle it with the mouse: the program looks for the area most similar to its surroundings, copies it and matches the colours;
- four sliders adjust the copied piece, and the image follows: width and height (from 50 to 200%), rotation (up to 90° each way)
  and trapezoid (wider at the top or bottom), to follow floorboards, tiles or a cornice running into the distance;
- "Copy from another spot" tries the next area, and a click in the image chooses the area to copy yourself;
- "Remove the last retouch" and Ctrl+Z go back, "Done" closes the tool.

![The middle chandelier erased, replaced by the ceiling next to it](docs/captures/en/defaut.jpg)

The blemish is circled in yellow, the copied area in blue dashes. The result is very good on a wooden floor, a sky, a lawn or a
wall, less so on a busy background: when another photo shows the place without the object, a mask is still preferable. Retouches follow
the orientation and the projection, apply when saving and are kept in the project. An area cannot exceed 80° in width, and the tool is
not offered for documents and flat surfaces.

## Retouching the nadir

The nadir is what lies below the camera. To erase a tripod there with photo editing software, "Nadir retouching", in the
ribbon and the Options menu, offers:

- **Extract the nadir…**: saves the ground seen from above, flat, like an ordinary photo (90° field of view);
- **Put back the retouched nadir…**: puts the image back into the panorama, with blended edges. Keep it square and whole;
  its size may change;
- **Remove the retouch**.

The retouch stays on the ground if you then change the orientation, and also applies when saving. The project keeps the location
of the retouched image, not the image itself: do not delete it.

## Continuing later: the project

"Save project" (Ctrl+Shift+S), in the File menu, writes a small `.pano` file with the list of photos, the
points, the masks, the centre, the projection, the specified lens and the other settings. "Open project…"
(Ctrl+Shift+O), or dropping the file into the window, restores them.

The photos are not in it: keep them. The project finds them if you move everything together, or if they are next to it.
If any are missing, they are named, and the project file is not replaced without asking you for its name. On closing, the
program offers to save any work done by hand.

### Reusing the settings of another project

With a panoramic head, the photos always follow each other in the same directions. Make a successful panorama, save its project, then
import the next series and choose File > "Reuse the settings of a project…". Type of image, projection, centre, tones, colours,
lens and saving options are reused. If both series have the same number of photos:

- a photo without detail (sky, plain ceiling) that nothing connects is placed as in the chosen project. This requires the connected
  photos to confirm, to within a few degrees, that both series follow the same directions;
- the masks can be reused too, which is useful for a tripod, always in the same place in the photos.

Points, retouches and photos set aside are not reused: they depend on the content of the images. "Undo" brings back the previous settings.
Batch processing offers the same for all its folders.

## Saving

"Save the panorama…" opens a window that sets up the file, then asks for its name:

- **Limits**: drag the edges of the frame on the image, or enter how much to crop on each side, in %.
- **Type**: JPEG, TIFF or PNG.
- **Compression**: JPEG quality, from 50 to 100; for TIFF (none, LZW, Deflate) and PNG, lossless.
- **16 bits per colour**, for TIFF and PNG, if a photo has more than 8 bits.
- **Keep the photos' date, camera and location**: copies into the file what the photos have in common (EXIF).
  Untick it to avoid publishing a location. A web page never contains any.
- **Size**: full, 8192, 3840 or 1920 pixels for the longest side, or a width of your choice. Never enlarged.

![The saving window](docs/captures/en/enregistrement.jpg)

The choices are kept until the program is closed, and in the project, except the limits, which belong to each image. A 360° photo that is cropped
or reduced keeps accurate GPano metadata.

### Gigapixel images

Take several rows of photos with a telephoto lens, from a single spot, with a good third of overlap; up to 1000 photos. The image keeps
the sharpness of the photos, and only the photographed part is computed. When it is larger than the computer's memory can handle in one go, the
saving window offers the size **Gigapixel: every detail of the photos**: the image is computed piece by piece and written to the disk as it goes.

- Photos taken in regular **n columns and m rows** are recognised automatically, whatever the order and the starting corner: a photo of the sky
  without detail is then put in its place. You can also enter this in Options > "Photos taken in a grid…": only neighbouring photos are
  compared, which is faster and avoids confusion, for example between the windows of a building. A wrong grid is reported and ignored.
  Keep the photos in the order they were taken; untick a failed photo instead of removing it, so that its place still counts.
- Choose TIFF, which has no size limit; above 4 GB it becomes a BigTIFF, to be opened with software that supports it.
- A JPEG stops at 65,500 pixels per side and about 2 billion pixels: the image is reduced if necessary, and the program tells you.
- "Stop", at the bottom of the window, interrupts the saving.
- The little planet keeps the ordinary size.

## Publishing as a web page

"Publish as a web page…", in the File menu, creates a single `.html` file that shows the panorama from the inside in a
browser, on a computer or a phone. The image is inside it, reduced to 8192 pixels wide at most: there is nothing else to
copy, and the page calls no external site. Open it with a double-click or put it on your website.

"Publish with every detail (gigapixel)…" shows the image flat instead, to be explored by zooming in to the smallest detail. It is
cut into small images, in a folder placed next to the page, and the browser only loads those it shows. Always copy the page and its
folder together. The limits chosen in the saving window apply.

## Exporting as cube faces

For virtual tour software that needs it, "Export as cube faces…", in the File menu, cuts a spherical photo
into six square images, in the displayed orientation. You enter a name, for example `room.jpg`; the program adds to each one:

| `_f` | `_b` | `_r` | `_l` | `_u` | `_d` |
|---|---|---|---|---|---|
| front | back | right | left | up | down |

The bottom of the `_u` face and the top of the `_d` face touch the front face. JPEG, TIFF or PNG. No file is replaced.

## Processing several panoramas at once

"Batch processing…", in the File menu, stitches a list of panoramas unattended:

- a **folder** of photos produces one fully automatic panorama; a folder that contains subfolders produces
  one per subfolder;
- a `.pano` **project** keeps its settings, including those for saving.

"Reuse those of a project…" applies to the folders the settings of an already successful panorama, with its masks if you wish.

The result is written next to the folder or the project, under the same name, without ever replacing a file. A failure is
explained in the list and does not stop the following ones.

![Two folders stitched, a third one refused](docs/captures/en/lots.jpg)

## 360° spherical photos

This mode is chosen automatically if the connected photos cover at least 70% of the sphere; otherwise,
choose "360° spherical photo". The program works out by itself the orientation of each photo,
the type of lens (standard, full-frame or circular fisheye), the focal length and the distortion.
It evens out exposure and vignetting, levels the horizon, then produces a 2:1 JPEG
carrying the metadata that 360° viewers recognise.

Suggested shots, always turning around the lens:

| Lens | Photos |
|---|---|
| Standard, about 65° field of view | 3 rows of 12 (horizon, +45°, -45°), plus zenith and nadir |
| Full-frame fisheye (180° diagonally) | 6 around, plus zenith and nadir |
| Circular fisheye (180° and more) | 4 around, plus zenith |

### Several lenses

You can mix different lenses or zooms, for example a sphere taken with a fisheye and
a few telephoto shots for a detail. Photos are grouped by their metadata (camera, lens,
focal length). If this is missing, the program tries to recognise by itself the photos taken differently; this is
less reliable, especially for similar zooms or views with little detail. Check the preview in that case.

### Lens and focal length

The field of view of each photo is first estimated from its EXIF data: 35 mm equivalent focal length, otherwise focal length and
sensor size; a fisheye is recognised by its name. This estimate guides the search, but the photos have the last word:
EXIF data that has become wrong, for example after cropping, is ignored.

If the EXIF data does not give the focal length, a window asks once per lens whether it is standard or fisheye, its focal length and
the sensor. Answering is optional and the preview is computed without waiting. The answer, which can be changed with
"Lens used for the photos…" in the Options menu, is followed to the letter; it is kept in the project. It
is most useful when only one photo was taken with a given lens.

### 360° cameras with two lenses

Drop the "dual fisheye" file directly (two discs side by side, including `.insp`):
its two halves are recognised, aligned and stitched. A 360° image already stitched by the camera
does not need this software.

If the panorama is tilted or lying on its side, because the sensor is mounted rotated in the camera, use
"Straighten" below the preview, usually with a 90° angle.

### Multiple exposures (HDR)

If the same view exists in several exposures (bracketing), drop all the photos: they are
grouped and merged automatically, in both modes. The middle exposure serves as the
reference; the bright photos bring out detail in the shadows, the dark ones in the windows and the sky.
The result is an ordinary image that can be displayed directly, not an HDR file.

Three sliders then appear below the preview: shadows, midtones and highlights. Towards the left, these
tones are taken from the darkest photo; towards the right, from the brightest. For example, lower
the highlights to recover the detail of a window, raise the shadows to open up dark areas.
The setting applies to the whole panorama and also when saving.

![Adjusting the tones of a sphere taken in three exposures](docs/captures/en/hdr.jpg)

### Control points

The "Control points…" window, in the Options menu, works in both modes: to connect a photo by hand, and to check the
points that link the photos.

#### Photos not placed

A photo without clear detail (ceiling, sky, plain wall) may not be connected automatically.
There are two ways to place it:

- **There is still something to aim at**: choose the photo on the left, a neighbour that is already placed on the
  right, then click a detail on one side. The program suggests the same one on the other side, to be confirmed with
  "Add this point" or corrected with a click. A magnifier follows the mouse. Two points are enough, three or four
  well spread out are better. Wheel to zoom, drag to move.
- **The photo is completely plain** (spherical photo only): enter its azimuth (0° at the centre of the panorama), its elevation
  (90° at the zenith, -90° at the ground) and its roll, then "Place the left photo".

![A detail chosen on the left and found on the right](docs/captures/en/points-de-controle.jpg)

The suggested position comes from the alignment if both photos are placed, otherwise from the points already set between them (at least one);
it is refined by comparing the pixels. The message tells a detail that was found apart from an approximate position.

The coloured dots are the points found by the program and used for the alignment, 40 at most per pair, spread
over the common area. Move the mouse over one to see its twin and the error between them. Place your own points where there are none.

#### List of points and quality

The table gives all the points, the program's and your own, for the two chosen photos or for all of them. Clicking a column
title sorts it; the largest errors come first initially. Choosing a row shows the point on its two photos, under the magnifiers.

![The list of points, sorted from worst to best](docs/captures/en/liste-points.jpg)

| Quality | Point from the program | Point set by hand |
|---|---|---|
| Good | error of at most 0.05% of the photo's longest side | at most 0.25% |
| Fair | at most 0.15% | at most 1% |
| Bad | beyond that | beyond that: often a click in the wrong place |

- **Delete the selection** (Delete key; Ctrl or Shift to choose several rows), then "Apply".
- **Delete the bad ones** removes all the bad points of the displayed list at once and recalculates. The new alignment may reveal
  a few others. Points are kept between two photos that would otherwise have too few to connect.
- **Restore the deleted points** gives the program its own points back. Ctrl+Z, in the main window, also undoes a deletion.

"Apply" recalculates the preview and the error of each point. At least two photos must connect
automatically, to determine the lens. Points, whether added or deleted, are kept in the project.

## Graphics card

If an OpenCL-compatible card (NVIDIA, AMD, Intel) is detected, it speeds up the comparison
of the photos for spheres and adjustable panoramas. Untick it in the settings to compute everything
on the processor; the result is equivalent.

## Settings

"Settings…", in the Options menu or with the gear at the top right (Ctrl+comma), adjusts the program itself:

- **Language**: English, French, or the same as the computer (the initial choice; English if the computer is not in French).
  The window changes at once, or at the next start if photos are open.
- **Window colours**: light, dark, or the same as the computer (the initial choice). The change is immediate.
- **Use the graphics card**.
- **Show "About" at startup**.

These choices are kept from one time to the next and are not part of projects.

![The main window in the dark theme](docs/captures/en/theme-sombre.jpg)

## File formats

| Reading | Depth |
|---|---|
| JPEG, BMP, WebP, INSP | 8 bits per colour |
| HEIC, HEIF, HIF (iPhone, Android, recent Sony) | 8 or 10 bits |
| PNG | 8 or 16 bits |
| TIFF | 8, 12, 16 bits, or 32-bit floating point |
| RAW: CR2, CR3, CRW, NEF, NRW, ARW, SR2, SRF, DNG, RAF, ORF, RW2, RWL, PEF, SRW, 3FR, ERF, KDC, MRW, IIQ | 16 bits |

Images are saved as JPEG, TIFF or PNG. If at least one photo has more than 8 bits, TIFF and
PNG are written in 16 bits by default, the choice to make for later retouching. Only JPEG carries the 360° metadata.

The JPEG also states its field of view, even for a partial panorama: in plain text in the EXIF description
("Champ visuel : 203.2 x 48.9 degres", always in French), and in XMP "GPano" (equirectangular projection, size of the complete
sphere and position of the image within it), which 360° viewers and virtual tour software read.

RAW files are developed neutrally, with the camera's white balance and the same settings
for all the photos. The rendering therefore differs from the camera's JPEG. If a view exists both in RAW and in
JPEG or HEIC with the same name, dropped together, only the RAW file is used.

HEIC files are turned the right way up and their Display P3 colours (iPhone) converted to sRGB. Only
the main image is read: not the video of a Live Photo, the depth map, or the HDR
supplement. HIF files recorded in HDR (HLG or PQ) open, but look dull.

JPEG, PNG, TIFF and WebP files that carry another colour profile (Adobe RGB, Display P3…) are also converted to sRGB.

Not supported: AVIF, RAW files from cameras released after about 2023 (a limit of the available version of
LibRaw) and lossy compressed DNG. Ignored photos are always reported.

## Building a Windows executable on your computer

    mvn package
    jpackage --type app-image --name PanoCreator --icon icone/PanoCreator.ico --input target/app --main-jar pano-creator.jar --main-class pano.Launcher --java-options "--enable-native-access=ALL-UNNAMED" --java-options "--sun-misc-unsafe-memory-access=allow" --dest target/dist

The program is in `target/dist/PanoCreator/PanoCreator.exe`. Copy the whole folder
to install it elsewhere; Java is not needed on the other computer.

## Limitations

- Joins go around close or moving objects when a neighbouring photo shows the
  same place without them; masks let you force this. A camera moved between two photos may leave visible shifts.
- The two lenses of a 360° camera are a few centimetres apart: an object less than about
  one metre away, placed on the join, may remain doubled or cut.
- Multiple exposures: an object that moves between two exposures may leave a ghost.
  A photo that is almost entirely white or black may be left out, which is reported.
- Gigapixel images: a photo of plain sky, with nothing in common with its neighbours, can only be placed if the photos form a regular grid.
- Each lens needs photos rich in detail shared with the others to be measured well.

## Code

The code, its comments and the commits are in French. The texts of the interface are written in French in the code and
translated by `src/main/resources/pano/anglais.txt`.

The [detailed code documentation](https://llang57.github.io/panoCreator/) (Javadoc, in French) is published after each change to `main`; `mvn javadoc:javadoc` writes it on
your computer, to `target/reports/apidocs`. The wiki is rebuilt at the same time, from the user guide and the `wiki` folder.

| Class | Role |
|---|---|
| `Launcher`, `PanoApp`, `MainView`, `MainController` | Startup, interface, background tasks |
| `Langue` | Language of the program and translation of its texts |
| `Icone` | Window icon |
| `Ruban` | Buttons below the menu, linked to its commands, and their icons |
| `Assemblage` | Computes the preview and the files from the user's choices, without any interface |
| `Couleurs`, `FenetreCouleurs` | Brightness, contrast, warmth and saturation of the finished image |
| `Historique` | Steps to undo and redo |
| `Lots`, `FenetreLots` | Batch processing: choice of panoramas, file names, window |
| `PageWeb` | Self-contained web page (`resources/pano/page.html`) |
| `Tuiles` | Web page that only loads what it shows (`resources/pano/page-tuiles.html`), and its small images |
| `Grille`, `FenetreGrille` | Photos taken in rows and columns: neighbours to compare, place of photos without detail |
| `Fenetre` | Computed part of an image too large to be computed whole |
| `GrandeImage` | Image computed piece by piece, without fitting in memory |
| `Ecrivain` | TIFF, BigTIFF, PNG and JPEG files written as they are computed |
| `Tampon` | Circled blemish, covered by a nearby area |
| `Gabarit` | Unconnected photos placed as in an already successful project |
| `Retouche` | Ground extracted flat, then put back into the sphere |
| `PanoramaStitcher` | Simple panorama (OpenCV's `Stitcher`) and cropping |
| `MosaiquePlate` | Flat surfaces: perspectives, overall adjustment and rendering |
| `Bouchage` | Slits left between the photos |
| `SphereStitcher` | Sequence of the steps of a sphere |
| `AlignementSpherique` | SIFT points, choice of lens, rotations, overall adjustment |
| `Objectif`, `Projection`, `Rotation` | Optical model and geometry |
| `IndiceObjectif`, `FenetreObjectifs` | Presumed type and focal length from the EXIF data or the user's answer |
| `FenetreVisionneuse`, `VuePanorama`, `Panorama` | Viewer: window, navigation, projection |
| `Champ` | Field of view and position of an image in the complete sphere |
| `Theme` | Light or dark colours of all the windows, including the Windows title bar |
| `Parametres`, `FenetreParametres` | Program preferences, kept from one time to the next |
| `APropos` | Version, project page and software used; shown at startup |
| `FenetreAide` | User guide window (`docs/aide.html` and `docs/aide-en.html`, embedded at build time) |
| `FenetrePoints`, `PointControle`, `Position` | Connecting photos by hand, list of points and their quality |
| `Masque`, `FenetreMasques`, `VueMasque` | Areas to erase or keep, painted on the photos |
| `Projet` | `.pano` file: photos and user's choices |
| `Report` | Position, on one photo, of a detail pointed out on another |
| `VueZoom`, `VueApercu` | Zoomable image, with markers and magnifier; preview of the main window |
| `Cadrage` | Centre and orientation chosen for the output image |
| `Pivot` | Rotation of the preview under the mouse, before the image is made again |
| `Exposition` | Gains per photo and vignetting |
| `Coutures`, `CoupeMinimale` | Path of the joins, going around objects |
| `FusionExpositions`, `Tons` | Grouping and merging the exposures of a view, balancing the tones |
| `RenduSpherique` | Equirectangular projection and multi-band blending |
| `ProjectionSortie`, `MiseAPlat` | Available projections and their setting; conversion of the equirectangular rendering |
| `Enregistrement`, `FenetreEnregistrement`, `VueCadre` | Limits, format, compression and size of the file |
| `Reperage` | Carries the limits set on the preview over to the final image of the `Stitcher` |
| `CarteGraphique` | Detection and activation of OpenCL |
| `BibliothequesNatives` | Loading of OpenCV, LibRaw and FFmpeg for each system; checked with `PanoCreator --verifier` |
| `LecteurRaw` | RAW development (LibRaw) |
| `LecteurHeic` | Reading of HEIC and HIF (FFmpeg) |
| `Prise` | Date, camera and location: read from the photos, written into the result |
| `ProfilCouleur` | Conversion of the photos to sRGB from their profile |
| `ImageService`, `Photo` | Reading, writing, 360° metadata, thumbnails |

## Licence

PanoCreator is distributed under the [MIT licence](LICENSE). The libraries it embeds keep their own licences.

## Credits

The screenshots use views taken from the panorama
[Old Hall](https://polyhaven.com/a/old_hall) by Sergej Majboroda, published by Poly Haven under the CC0 licence.

The ribbon icons come from Google's [Material Design](https://github.com/google/material-design-icons), under the Apache 2.0 licence,
like those of editeurPanovisu. Three were drawn in the same style.
