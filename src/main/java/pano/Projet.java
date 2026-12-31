package pano;

import static pano.Langue.t;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Travail en cours, tel qu'il est écrit dans un fichier « .pano » : la liste des photos, sans les photos elles-mêmes,
 * et tout ce que l'utilisateur a choisi. Le calage n'y est pas, il se recalcule.
 *
 * @param points    comme {@code positions} et {@code masques}, désigne les photos par {@link Photo#id}
 * @param ecartes   points trouvés par le programme et supprimés par l'utilisateur
 * @param exclues   photos présentes mais non utilisées
 * @param objectifs réponses de l'utilisateur, par {@link Photo#optique}
 * @param retouche  du sol, null s'il n'y en a pas ; {@link #lire} n'en charge pas l'image
 * @param couleurs  retouche des couleurs de l'image finie
 * @param tampons   défauts recouverts, dans l'ordre
 * @param reperes   orientation des photos au moment où {@code cadrage} a été choisi
 * @param gabarit   orientation des mêmes photos dans le projet dont on a repris les réglages, voir {@link Gabarit}
 * @param grille    disposition des photos indiquée par l'utilisateur ; null pour la reconnaître
 */
record Projet(List<Reference> photos, MainView.Type type, List<PointControle> points, List<PointControle> ecartes,
              Set<String> exclues, Map<String, Position> positions,
              Map<String, Masque> masques, Map<String, IndiceObjectif> objectifs, Cadrage cadrage, Map<String, double[]> reperes,
              boolean orientable, ProjectionSortie projectionPanorama, ProjectionSortie projectionSphere,
              Map<ProjectionSortie, Double> reglages, Tons tons, boolean recadrer, Enregistrement enregistrement, Retouche retouche,
              Couleurs couleurs, List<Tampon> tampons, Map<String, double[]> gabarit, Grille grille) {

    /** Projet sans couleurs, défaut recouvert, gabarit ni grille. */
    Projet(List<Reference> photos, MainView.Type type, List<PointControle> points, List<PointControle> ecartes,
           Set<String> exclues, Map<String, Position> positions,
           Map<String, Masque> masques, Map<String, IndiceObjectif> objectifs, Cadrage cadrage, Map<String, double[]> reperes,
           boolean orientable, ProjectionSortie projectionPanorama, ProjectionSortie projectionSphere,
           Map<ProjectionSortie, Double> reglages, Tons tons, boolean recadrer, Enregistrement enregistrement, Retouche retouche) {
        this(photos, type, points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes, orientable, projectionPanorama,
                projectionSphere, reglages, tons, recadrer, enregistrement, retouche, Couleurs.NEUTRE, List.of(), Map.of(), null);
    }

    static final String EXTENSION = "pano";
    /** Un projet n'annonce la version 2 que s'il décrit une surface plate, inconnue des programmes 1.5 et plus anciens. */
    private static final int VERSION = 2;

    /** Photo du projet : son fichier, et la moitié de l'image pour une caméra 360°. */
    record Reference(Path fichier, Photo.Partie partie) {
        /** Même identifiant que {@link Photo#id()}. */
        String id() {
            return Photo.id(fichier, partie);
        }
    }

    /** Écrit à côté puis renomme : une panne pendant l'écriture n'abîme pas l'ancien fichier. */
    void ecrire(Path fichier) throws IOException {
        StringWriter texte = new StringWriter();
        proprietes(fichier.toAbsolutePath().getParent()).store(texte, "Projet PanoCreator");
        Path provisoire = Files.createTempFile(fichier.toAbsolutePath().getParent(), "projet", ".tmp");
        try {
            Files.writeString(provisoire, texte.toString());
            Files.move(provisoire, fichier, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(provisoire);
        }
    }

    /** Vrai si l'utilisateur n'a rien changé, orientation et enregistrement mis à part. */
    boolean memesChoix(Projet p) {
        return memeCalage(p.avecOrientable(orientable)) && masques.equals(p.masques) && projectionPanorama == p.projectionPanorama
                && projectionSphere == p.projectionSphere && reglages.equals(p.reglages) && tons.equals(p.tons)
                && Retouche.memeImage(retouche, p.retouche) && couleurs.equals(p.couleurs) && tampons.equals(p.tampons);
    }

    /** Vrai si les photos se raccordent de la même façon : le calage de l'un sert pour l'autre. */
    boolean memeCalage(Projet p) {
        return photos.equals(p.photos) && type == p.type && points.equals(p.points) && ecartes.equals(p.ecartes) && exclues.equals(p.exclues) && positions.equals(p.positions) && gabarit.equals(p.gabarit) && Objects.equals(grille, p.grille)
                && objectifs.equals(p.objectifs) && orientable == p.orientable && recadrer == p.recadrer;
    }

    private Projet avecOrientable(boolean autre) {
        return new Projet(photos, type, points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes, autre, projectionPanorama,
                projectionSphere, reglages, tons, recadrer, enregistrement, retouche, couleurs, tampons, gabarit, grille);
    }

    /** Même projet, avec une autre retouche du sol. */
    Projet avec(Retouche autre) {
        return new Projet(photos, type, points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes, orientable, projectionPanorama,
                projectionSphere, reglages, tons, recadrer, enregistrement, autre, couleurs, tampons, gabarit, grille);
    }

    /** Même projet, avec d'autres couleurs. */
    Projet avec(Couleurs autres) {
        return new Projet(photos, type, points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes, orientable, projectionPanorama,
                projectionSphere, reglages, tons, recadrer, enregistrement, retouche, autres, tampons, gabarit, grille);
    }

    /** Même projet, avec d'autres réglages d'enregistrement. */
    Projet avec(Enregistrement autre) {
        return new Projet(photos, type, points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes, orientable, projectionPanorama,
                projectionSphere, reglages, tons, recadrer, autre, retouche, couleurs, tampons, gabarit, grille);
    }

    /**
     * Les mêmes photos avec les réglages d'un autre projet. Ce qui concerne une photo passe à celle de même rang, si les deux
     * séries en comptent autant. Points, retouches et photos écartées tiennent au contenu des images : ceux d'ici restent.
     *
     * @param lues photos de ce projet, dans le même ordre
     */
    Projet selon(Projet modele, List<Photo> lues, boolean avecMasques) {
        Map<String, IndiceObjectif> optiques = new HashMap<>(objectifs);
        Set<String> signatures = new HashSet<>();
        for (Photo p : lues) signatures.add(p.optique());
        modele.objectifs.forEach((optique, indice) -> {
            if (signatures.contains(optique)) optiques.put(optique, indice);
            else if (signatures.size() == 1 && modele.objectifs.size() == 1) optiques.put(signatures.iterator().next(), indice);
        });
        boolean parRang = modele.photos.size() == photos.size();
        Map<String, double[]> places = parRang ? parRang(modele, modele.reperes) : Map.of();
        Map<String, Masque> effaces = parRang && avecMasques ? parRang(modele, modele.masques) : masques;
        Cadrage oriente = places.isEmpty() ? cadrage : modele.cadrage;
        Retouche sol = retouche;
        List<Tampon> recouverts = tampons;
        // Le cadrage repris compte depuis le repère du modèle : ce qui reste d'ici doit l'y rejoindre.
        for (String id : places.keySet())
            if (reperes.containsKey(id)) {
                double[] pivot = Rotation.produit(places.get(id), Rotation.transposee(reperes.get(id)));
                sol = Assemblage.reancrer(sol, pivot);
                recouverts = Assemblage.reancrer(recouverts, pivot);
                break;
            }
        return new Projet(photos, modele.type, points, ecartes, exclues, positions, effaces, optiques, oriente, places.isEmpty() ? reperes : places,
                modele.orientable, modele.projectionPanorama, modele.projectionSphere, modele.reglages, modele.tons, modele.recadrer,
                modele.enregistrement, sol, modele.couleurs, recouverts, places,
                parRang ? modele.grille : grille);
    }

    private <T> Map<String, T> parRang(Projet modele, Map<String, T> parPhoto) {
        Map<String, T> r = new HashMap<>();
        for (int i = 0; i < photos.size(); i++) {
            T v = parPhoto.get(modele.photos.get(i).id());
            if (v != null) r.put(photos.get(i).id(), v);
        }
        return r;
    }

    /** Explique que la place des photos n'a pas pu être reprise de ce projet ; vide si elle l'a été. */
    String ecartDeNombre(int nombre) {
        return nombre == photos.size() ? "" : t(" Le projet repris compte {0} photos et non {1} : ses réglages sont repris, mais pas la place des photos.", photos.size(), nombre);
    }

    /** Assemblage automatique, sans aucun choix de l'utilisateur. */
    static Projet vierge(List<Photo> photos, Enregistrement enregistrement) {
        return new Projet(photos.stream().map(p -> new Reference(p.fichier(), p.partie())).toList(), MainView.Type.AUTO, List.of(), List.of(), Set.of(), Map.of(),
                Map.of(), Map.of(), Cadrage.NEUTRE, Map.of(), false, ProjectionSortie.SPHERIQUE, ProjectionSortie.EQUIRECTANGULAIRE,
                Map.of(), Tons.NEUTRE, true, enregistrement, null);
    }

    /** De quoi savoir si le travail a changé. L'orientation n'y est pas : un nouveau calage la réécrit autrement. */
    Properties empreinte() {
        Properties p = proprietes(null);
        p.keySet().removeIf(k -> k.toString().matches("(cadrage|reperes|enregistrement|orientable|sol.rotation|tampon\\.).*"));
        return p;
    }

    private Properties proprietes(Path dossier) {
        Properties p = new Properties();
        p.setProperty("version", type == MainView.Type.PLAT ? "2" : "1");
        Map<String, Integer> rangs = new HashMap<>();
        for (int i = 0; i < photos.size(); i++) {
            Reference r = photos.get(i);
            rangs.put(r.id(), i);
            situer(p, "photo." + i, r.fichier, dossier);
            p.setProperty("photo." + i + ".partie", r.partie.name());
            if (exclues.contains(r.id())) p.setProperty("photo." + i + ".exclue", "true");
        }
        p.setProperty("type", type.name());
        ecrire(p, "point.", points, rangs);
        ecrire(p, "ecarte.", ecartes, rangs);
        positions.forEach((id, v) -> {
            if (rangs.containsKey(id)) p.setProperty("position." + rangs.get(id), nombres(v.azimut(), v.elevation(), v.roulis()));
        });
        masques.forEach((id, m) -> {
            if (rangs.containsKey(id)) p.setProperty("masque." + rangs.get(id), m.largeur() + " " + m.hauteur() + " " + comprimer(m.teintes()));
        });
        int numero = 0;
        for (var o : new java.util.TreeMap<>(objectifs).entrySet()) {
            p.setProperty("objectif." + numero + ".photos", o.getKey());
            p.setProperty("objectif." + numero + ".type", o.getValue().type() == null ? "" : o.getValue().type().name());
            p.setProperty("objectif." + numero++ + ".focale", nombres(o.getValue().focale()));
        }
        p.setProperty("cadrage.niveau", nombres(cadrage.niveau()));
        p.setProperty("cadrage.vue", nombres(cadrage.vue()));
        p.setProperty("cadrage.neutre", String.valueOf(cadrage == Cadrage.NEUTRE));
        p.setProperty("cadrage.horizontal", String.valueOf(cadrage.centreHorizontal()));
        p.setProperty("cadrage.vertical", String.valueOf(cadrage.centreVertical()));
        reperes.forEach((id, r) -> {
            if (rangs.containsKey(id)) p.setProperty("reperes." + rangs.get(id), nombres(r));
        });
        gabarit.forEach((id, r) -> {
            if (rangs.containsKey(id)) p.setProperty("gabarit." + rangs.get(id), nombres(r));
        });
        if (grille != null) p.setProperty("grille", grille.colonnes() + " " + grille.rangees() + " " + grille.parcours().name());
        p.setProperty("orientable", String.valueOf(orientable));
        p.setProperty("projection.panorama", projectionPanorama.name());
        p.setProperty("projection.sphere", projectionSphere.name());
        reglages.forEach((k, v) -> p.setProperty("reglage." + k.name(), nombres(v)));
        p.setProperty("tons", nombres(tons.clairs(), tons.moyens(), tons.fonces()));
        p.setProperty("couleurs", nombres(couleurs.luminosite(), couleurs.contraste(), couleurs.chaleur(), couleurs.saturation()));
        p.setProperty("recadrer", String.valueOf(recadrer));
        if (retouche != null) {
            p.setProperty("sol.rotation", nombres(retouche.rotation()));
            if (retouche.posee()) situer(p, "sol", retouche.fichier(), dossier);
        }
        // Les zones suivent le repère du calage, comme le cadrage : seule cette ligne dit si l'utilisateur y a touché.
        p.setProperty("tampons", String.join(" ", tampons.stream().map(t -> String.valueOf(t.essai())).toList()));
        if (tampons.stream().anyMatch(t -> !t.forme().equals(Tampon.Forme.NEUTRE)))
            p.setProperty("tampons.formes", String.join(" ", tampons.stream().map(Tampon::forme)
                    .map(f -> nombres(f.largeur(), f.hauteur(), f.rotation(), f.trapeze())).toList()));
        for (int i = 0; i < tampons.size(); i++) {
            Tampon t = tampons.get(i);
            if (t.bas() != null) p.setProperty("tampon." + i + ".bas", nombres(t.bas()));
            p.setProperty("tampon." + i + ".contour", nombres(Arrays.stream(t.contour()).flatMapToDouble(Arrays::stream).map(v -> Math.round(v * 1e7) / 1e7).toArray()));
            if (t.visee() != null) p.setProperty("tampon." + i + ".visee", nombres(t.visee()));
            if (t.deplacement() != null) p.setProperty("tampon." + i + ".deplacement", nombres(t.deplacement()));
        }
        Enregistrement e = enregistrement;
        p.setProperty("enregistrement.format", e.format().name());
        p.setProperty("enregistrement.qualite", String.valueOf(e.qualite()));
        p.setProperty("enregistrement.compression", e.compression().name());
        p.setProperty("enregistrement.seizeBits", String.valueOf(e.seizeBits()));
        p.setProperty("enregistrement.taille", e.taille().name());
        p.setProperty("enregistrement.largeur", String.valueOf(e.largeur()));
        p.setProperty("enregistrement.informations", String.valueOf(e.informations()));
        p.setProperty("enregistrement.limites", nombres(e.limites().gauche(), e.limites().haut(), e.limites().droite(), e.limites().bas()));
        return p;
    }

    private static void ecrire(Properties p, String cle, List<PointControle> points, Map<String, Integer> rangs) {
        int numero = 0;
        for (PointControle c : points)
            if (rangs.containsKey(c.photoA()) && rangs.containsKey(c.photoB()))
                p.setProperty(cle + numero++, rangs.get(c.photoA()) + " " + nombres(c.ua(), c.va()) + " " + rangs.get(c.photoB()) + " " + nombres(c.ub(), c.vb()));
    }

    private static List<PointControle> points(Properties p, String cle, List<Reference> photos) {
        List<PointControle> points = new ArrayList<>();
        for (int i = 0; p.containsKey(cle + i); i++) {
            double[] v = nombres(p, cle + i, 6);
            points.add(new PointControle(photos.get((int) v[0]).id(), v[1], v[2], photos.get((int) v[3]).id(), v[4], v[5]));
        }
        return points;
    }

    private static void situer(Properties p, String cle, Path fichier, Path dossier) {
        Path absolu = fichier.toAbsolutePath().normalize();
        p.setProperty(cle + ".fichier", absolu.toString());
        // Le chemin relatif permet de déplacer ensemble le projet et ses photos, même vers un autre système.
        if (dossier != null && absolu.getRoot().equals(dossier.getRoot()))
            p.setProperty(cle + ".relatif", dossier.normalize().relativize(absolu).toString().replace('\\', '/'));
    }

    /** Lit un projet ; refuse un fichier abîmé ou écrit par une version plus récente. */
    static Projet lire(Path fichier) throws IOException {
        try {
            Properties p = new Properties();
            p.load(new StringReader(Files.readString(fichier)));
            if (entier(p, "version") > VERSION)
                throw new IOException(t("Ce projet vient d'une version plus récente de PanoCreator : mettez le programme à jour."));
            return lire(p, fichier.toAbsolutePath().getParent());
        } catch (java.nio.charset.CharacterCodingException | RuntimeException | DataFormatException e) {
            throw new IOException(t("Ce fichier n'est pas un projet PanoCreator, ou il est abîmé : {0}", fichier.getFileName()), e);
        }
    }

    private static Projet lire(Properties p, Path dossier) throws DataFormatException {
        List<Reference> photos = new ArrayList<>();
        for (int i = 0; p.containsKey("photo." + i + ".fichier"); i++)
            photos.add(new Reference(retrouver(p.getProperty("photo." + i + ".fichier"), p.getProperty("photo." + i + ".relatif"), dossier),
                    Photo.Partie.valueOf(texte(p, "photo." + i + ".partie"))));
        List<PointControle> points = points(p, "point.", photos), ecartes = points(p, "ecarte.", photos);
        Set<String> exclues = new HashSet<>();
        Map<String, Position> positions = new HashMap<>();
        Map<String, Masque> masques = new HashMap<>();
        Map<String, double[]> reperes = new HashMap<>(), gabarit = new HashMap<>();
        for (int i = 0; i < photos.size(); i++) {
            String id = photos.get(i).id();
            if (p.containsKey("photo." + i + ".exclue")) exclues.add(id);
            if (p.containsKey("position." + i)) {
                double[] v = nombres(p, "position." + i, 3);
                positions.put(id, new Position(v[0], v[1], v[2]));
            }
            if (p.containsKey("masque." + i)) {
                String[] m = texte(p, "masque." + i).split(" ");
                int l = Integer.parseInt(m[0]), h = Integer.parseInt(m[1]);
                if (l < 1 || h < 1 || l > 4000 || h > 4000) throw new IllegalArgumentException("Taille de masque");
                masques.put(id, new Masque(l, h, decomprimer(m[2], l * h)));
            }
            if (p.containsKey("reperes." + i)) reperes.put(id, nombres(p, "reperes." + i, 9));
            if (p.containsKey("gabarit." + i)) gabarit.put(id, nombres(p, "gabarit." + i, 9));
        }
        Map<String, IndiceObjectif> objectifs = new LinkedHashMap<>();
        for (int i = 0; p.containsKey("objectif." + i + ".photos"); i++) {
            String type = texte(p, "objectif." + i + ".type");
            objectifs.put(p.getProperty("objectif." + i + ".photos"), new IndiceObjectif(type.isEmpty() ? null : Objectif.Type.valueOf(type),
                    nombres(p, "objectif." + i + ".focale", 1)[0], true));
        }
        Cadrage cadrage = vrai(p, "cadrage.neutre") ? Cadrage.NEUTRE : new Cadrage(nombres(p, "cadrage.niveau", 9), nombres(p, "cadrage.vue", 9),
                vrai(p, "cadrage.horizontal"), vrai(p, "cadrage.vertical"));
        Map<ProjectionSortie, Double> reglages = new EnumMap<>(ProjectionSortie.class);
        for (ProjectionSortie s : ProjectionSortie.values())
            if (p.containsKey("reglage." + s.name()))
                reglages.put(s, Math.clamp(nombres(p, "reglage." + s.name(), 1)[0], s.min, s.max));
        double[] t = nombres(p, "tons", 3), c = nombres(p, "enregistrement.limites", 4);
        if (c[0] < 0 || c[1] < 0 || c[2] > 1 || c[3] > 1 || c[0] >= c[2] || c[1] >= c[3]) throw new IllegalArgumentException("Limites");
        return new Projet(photos, MainView.Type.valueOf(texte(p, "type")), points, ecartes, exclues, positions, masques, objectifs, cadrage, reperes,
                vrai(p, "orientable"), projection(p, "projection.panorama", ProjectionSortie.POUR_PANORAMA),
                projection(p, "projection.sphere", ProjectionSortie.POUR_SPHERE), reglages, new Tons(t[0], t[1], t[2]), vrai(p, "recadrer"),
                new Enregistrement(Enregistrement.Format.valueOf(texte(p, "enregistrement.format")),
                        Math.clamp(entier(p, "enregistrement.qualite"), 1, 100),
                        Enregistrement.Compression.valueOf(texte(p, "enregistrement.compression")), vrai(p, "enregistrement.seizeBits"),
                        Enregistrement.Taille.valueOf(texte(p, "enregistrement.taille")), Math.max(0, entier(p, "enregistrement.largeur")),
                        new Enregistrement.Limites(c[0], c[1], c[2], c[3]), !"false".equals(p.getProperty("enregistrement.informations"))),
                !p.containsKey("sol.rotation") ? null : new Retouche(!p.containsKey("sol.fichier") ? null
                        : retrouver(p.getProperty("sol.fichier"), p.getProperty("sol.relatif"), dossier), nombres(p, "sol.rotation", 9), null),
                p.containsKey("couleurs") ? Couleurs.de(nombres(p, "couleurs", 4)) : Couleurs.NEUTRE, tampons(p), gabarit, grille(p));
    }

    private static Grille grille(Properties p) {
        if (!p.containsKey("grille")) return null;
        String[] g = texte(p, "grille").split(" ");
        Grille grille = new Grille(Integer.parseInt(g[0]), Integer.parseInt(g[1]), Grille.Parcours.valueOf(g[2]));
        if (grille.colonnes() < 1 || grille.rangees() < 1 || grille.colonnes() > RenduSpherique.PHOTOS_MAX || grille.rangees() > RenduSpherique.PHOTOS_MAX)
            throw new IllegalArgumentException("Grille");
        return grille;
    }

    private static List<Tampon> tampons(Properties p) {
        List<Tampon> tampons = new ArrayList<>();
        String[] essais = p.getProperty("tampons", "").split(" ");
        double[] formes = p.containsKey("tampons.formes") ? nombres(p, "tampons.formes", 4 * essais.length) : null;
        for (int i = 0; i < essais.length && !essais[i].isEmpty(); i++) {
            String cle = "tampon." + i;
            double[] v = nombres(p, cle + ".contour", texte(p, cle + ".contour").split(" ").length);
            if (v.length < 9 || v.length % 3 != 0 || v.length > 3000) throw new IllegalArgumentException(cle);
            double[][] contour = new double[v.length / 3][];
            for (int k = 0; k < contour.length; k++) contour[k] = Rotation.unitaire(Arrays.copyOfRange(v, 3 * k, 3 * k + 3));
            tampons.add(Tampon.relire(Integer.parseInt(essais[i]), contour, p.containsKey(cle + ".visee") ? nombres(p, cle + ".visee", 3) : null,
                    p.containsKey(cle + ".deplacement") ? nombres(p, cle + ".deplacement", 9) : null,
                    formes == null ? Tampon.Forme.NEUTRE : Tampon.Forme.de(Arrays.copyOfRange(formes, 4 * i, 4 * i + 4)),
                    p.containsKey(cle + ".bas") ? Rotation.unitaire(nombres(p, cle + ".bas", 3)) : null));
        }
        return tampons;
    }

    /** À sa place d'après le projet, puis à son ancienne adresse, puis à côté du projet. */
    private static Path retrouver(String absolu, String relatif, Path dossier) {
        List<Path> essais = new ArrayList<>();
        if (relatif != null) essais.add(chemin(dossier, relatif));
        essais.add(chemin(dossier, absolu));
        essais.add(chemin(dossier, absolu.substring(Math.max(absolu.lastIndexOf('/'), absolu.lastIndexOf('\\')) + 1)));
        return essais.stream().filter(f -> f != null && Files.isRegularFile(f)).findFirst()
                .orElse(essais.getLast() != null ? essais.getLast() : dossier.resolve("photo"));
    }

    /** null pour un nom que ce système n'accepte pas. */
    private static Path chemin(Path dossier, String nom) {
        try {
            return dossier.resolve(nom).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static ProjectionSortie projection(Properties p, String cle, List<ProjectionSortie> permises) {
        ProjectionSortie lue = ProjectionSortie.valueOf(texte(p, cle));
        if (!permises.contains(lue)) throw new IllegalArgumentException(cle);
        return lue;
    }

    private static String texte(Properties p, String cle) {
        String v = p.getProperty(cle);
        if (v == null) throw new IllegalArgumentException("Absent : " + cle);
        return v;
    }

    private static int entier(Properties p, String cle) {
        return Integer.parseInt(texte(p, cle));
    }

    private static boolean vrai(Properties p, String cle) {
        return Boolean.parseBoolean(texte(p, cle));
    }

    private static String nombres(double... v) {
        return String.join(" ", Arrays.stream(v).mapToObj(Double::toString).toList());
    }

    private static double[] nombres(Properties p, String cle, int combien) {
        double[] v = Arrays.stream(texte(p, cle).split(" ")).mapToDouble(Double::parseDouble).toArray();
        if (v.length != combien || !Arrays.stream(v).allMatch(Double::isFinite)) throw new IllegalArgumentException(cle);
        return v;
    }

    private static String comprimer(byte[] octets) {
        Deflater d = new Deflater();
        try {
            d.setInput(octets);
            d.finish();
            ByteArrayOutputStream sortie = new ByteArrayOutputStream();
            byte[] tampon = new byte[8192];
            while (!d.finished()) sortie.write(tampon, 0, d.deflate(tampon));
            return new String(Base64.getEncoder().encode(sortie.toByteArray()), StandardCharsets.US_ASCII);
        } finally {
            d.end();
        }
    }

    private static byte[] decomprimer(String texte, int taille) throws DataFormatException {
        Inflater i = new Inflater();
        try {
            i.setInput(Base64.getDecoder().decode(texte));
            byte[] octets = new byte[taille];
            int lus = 0;
            while (lus < taille) {
                int n = i.inflate(octets, lus, taille - lus);
                if (n == 0) throw new DataFormatException("Masque incomplet");
                lus += n;
            }
            for (byte b : octets) if (b < Masque.RIEN || b > Masque.GARDER) throw new DataFormatException("Teinte inconnue");
            return octets;
        } finally {
            i.end();
        }
    }
}
