"""Fabrique les pages du wiki GitHub à partir du mode d'emploi (docs/aide.html et docs/aide-en.html).

    python wiki/generer.py <dossier de destination>

Les pages sans équivalent dans l'aide (accueil, installation, pied de page) sont écrites à la main à côté de ce script.
Une rubrique de l'aide qui n'est rangée dans aucune page, un lien ou une image introuvable arrêtent le script.
"""
import re
import shutil
import sys
from html.parser import HTMLParser
from pathlib import Path

ICI = Path(__file__).resolve().parent
DOCS = ICI.parent / 'docs'
WIKI = 'https://github.com/llang57/panoCreator/wiki'
IMAGES = 'https://raw.githubusercontent.com/llang57/panoCreator/main/docs/'

# Titre français, titre anglais, rubriques de l'aide. Les titres font l'adresse des pages : les changer casse les liens existants.
PAGES = [
    ('Installer PanoCreator', 'Installing PanoCreator', None),
    ('Premier panorama', 'First panorama', ['debut']),
    ('Bien choisir ses photos', 'Choosing your photos', ['photos', 'fichiers', 'objectif']),
    ('Photo sphérique', 'Spherical photo', ['sphere']),
    ('Document ou mur', 'Document or wall', ['plat']),
    ('Centre et projection', 'Centre and projection', ['centre', 'projection']),
    ('Lumière et couleurs', 'Light and colours', ['lumiere', 'couleurs']),
    ('Points de contrôle', 'Control points', ['points', 'liste']),
    ('Effacer et retoucher', 'Erasing and retouching', ['masques', 'defaut', 'sol']),
    ('Enregistrer et partager', 'Saving and sharing', ['enregistrer', 'visionneuse', 'web', 'cube']),
    ('Projets et lots', 'Projects and batches', ['projet', 'lots']),
    ('Paramètres', 'Settings', ['parametres']),
    ('En cas de problème', 'Troubleshooting', ['problemes']),
]


class Noeud:
    def __init__(self, nom, attributs=()):
        self.nom, self.attributs, self.contenu = nom, dict(attributs), []

    def enfants(self):
        return [c for c in self.contenu if isinstance(c, Noeud)]

    def texte(self):
        return ''.join(c.texte() if isinstance(c, Noeud) else c for c in self.contenu)


class Lecteur(HTMLParser):
    def __init__(self):
        super().__init__()
        self.pile = [Noeud('racine')]

    def handle_starttag(self, nom, attributs):
        noeud = Noeud(nom, attributs)
        self.pile[-1].contenu.append(noeud)
        if nom != 'img':
            self.pile.append(noeud)

    def handle_endtag(self, nom):
        if self.pile.pop().nom != nom:
            raise ValueError(f'balise </{nom}> inattendue, ligne {self.getpos()[0]}')

    def handle_data(self, texte):
        self.pile[-1].contenu.append(texte)


def adresse(titre):
    return f'{WIKI}/{titre.replace(" ", "-")}'


def ancre(titre):
    """Ancre que GitHub donne à un titre."""
    return re.sub(r'[^\w\- ]', '', titre.lower()).replace(' ', '-')


def rubriques(fichier):
    html = fichier.read_text(encoding='utf-8')
    lecteur = Lecteur()
    lecteur.feed(html[html.index('<main>') + len('<main>'):html.index('</main>')])
    trouvees, courante = {}, []          # ce qui précède la première rubrique est remplacé par l'accueil du wiki
    for noeud in lecteur.pile[0].enfants():
        if noeud.nom == 'h2':
            courante = trouvees[noeud.attributs['id']] = []
        courante.append(noeud)
    return trouvees


def en_ligne(noeud, liens):
    morceaux = []
    for c in noeud.contenu:
        if isinstance(c, str):
            morceaux.append(re.sub(r'([_*])', r'\\\1', re.sub(r'\s+', ' ', c)))
        elif c.nom == 'b':
            morceaux.append(f'**{en_ligne(c, liens).strip()}**')
        elif c.nom == 'a':
            cible = c.attributs['href']
            morceaux.append(f'[{en_ligne(c, liens)}]({liens[cible[1:]] if cible.startswith("#") else cible})')
        else:
            raise ValueError(f'balise <{c.nom}> non prévue dans un paragraphe')
    return ''.join(morceaux)


def bloc(noeud, seule, liens):
    """Un bloc en Markdown. Une rubrique seule sur sa page perd son titre, que GitHub affiche déjà."""
    if noeud.nom == 'h2':
        return '' if seule else '## ' + en_ligne(noeud, liens)
    if noeud.nom == 'h3':
        return ('## ' if seule else '### ') + en_ligne(noeud, liens)
    if noeud.nom == 'p':
        return ('> ' if noeud.attributs.get('class') == 'note' else '') + en_ligne(noeud, liens)
    if noeud.nom in ('ul', 'ol'):
        return '\n'.join((f'{i}. ' if noeud.nom == 'ol' else '- ') + en_ligne(e, liens) for i, e in enumerate(noeud.enfants(), 1))
    if noeud.nom == 'img':
        return f'![{noeud.attributs["alt"]}]({IMAGES}{noeud.attributs["src"]})'
    if noeud.nom == 'table':
        lignes = ['| ' + ' | '.join(en_ligne(c, liens) for c in ligne.enfants()) + ' |' for ligne in noeud.enfants()]
        return '\n'.join([lignes[0], '|' + '---|' * len(noeud.enfants()[0].enfants()), *lignes[1:]])
    raise ValueError(f'balise <{noeud.nom}> non prévue')


def convertir(fichier, langue, invitation, destination):
    aide = rubriques(fichier)
    liens = {}
    for page in PAGES:
        for r in page[2] or []:
            liens[r] = adresse(page[langue]) + ('' if len(page[2]) == 1 else '#' + ancre(aide[r][0].texte()))
    if set(liens) != set(aide):
        raise ValueError(f'{fichier.name} : rubriques à ranger dans PAGES : {sorted(set(aide) ^ set(liens))}')
    for page in PAGES:
        if page[2]:
            blocs = [bloc(n, len(page[2]) == 1, liens) for r in page[2] for n in aide[r]]
            ecrire(destination, page[langue], [f'*[{invitation}]({adresse(page[1 - langue])})*', *filter(None, blocs)])


def ecrire(destination, titre, blocs):
    (destination / f'{titre.replace(" ", "-")}.md').write_text('\n\n'.join(blocs) + '\n', encoding='utf-8', newline='\n')


def verifier(destination):
    pages = {f.stem: f.read_text(encoding='utf-8') for f in destination.glob('*.md')}
    for nom, texte in pages.items():
        for lien in re.findall(re.escape(WIKI) + r'/([^)\s]+)', texte):
            page, _, cible = lien.partition('#')
            titres = re.findall(r'^#+ (.*)$', pages.get(page, ''), re.M)
            if page not in pages or cible and cible not in map(ancre, titres):
                raise ValueError(f'{nom} : lien vers une page ou un titre absent, {lien}')
        for image in re.findall(re.escape(IMAGES) + r'([^)\s]+)', texte):
            if not (DOCS / image).is_file():
                raise ValueError(f'{nom} : image absente, {image}')
    print(f'{len(pages)} pages, liens et images vérifiés')


def main():
    destination = Path(sys.argv[1])
    destination.mkdir(parents=True, exist_ok=True)
    for page in ICI.glob('*.md'):
        shutil.copy(page, destination)
    convertir(DOCS / 'aide.html', 0, 'Read in English', destination)
    convertir(DOCS / 'aide-en.html', 1, 'Lire en français', destination)
    listes = ['\n'.join(f'- [{p[i]}]({adresse(p[i])})' for p in PAGES) for i in (0, 1)]
    ecrire(destination, '_Sidebar', [f'**[Français]({WIKI})**', listes[0], f'**[English]({adresse("Home English")})**', listes[1]])
    verifier(destination)


main()
