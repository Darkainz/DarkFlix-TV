# Site de DarkFlix

Page de présentation et de téléchargement de l'application. Elle ne lit aucune vidéo et n'a ni compte,
ni catalogue, ni serveur : le résultat de la construction est un dossier de fichiers statiques.

## Commandes

Node 22.12 ou plus récent. Depuis `website/` :

| Commande | Effet |
| --- | --- |
| `npm ci` | installe les dépendances |
| `npm run dev` | serveur de développement |
| `npm run build` | construit le site dans `dist/` |
| `npm run preview` | sert `dist/` |
| `npm run check` | vérification des types |
| `npm test` | tests unitaires (Vitest) |
| `npm run test:e2e` | construit le site puis le teste dans Edge (Playwright, axe) |

Les tests de navigateur utilisent le Microsoft Edge installé sur la machine et répondent eux-mêmes à la
place de l'API GitHub.

## Organisation

| Dossier | Contenu |
| --- | --- |
| `src/pages`, `src/layouts`, `src/components` | la page, section par section (Astro) |
| `src/data/site.ts` | textes et images |
| `src/lib` | lecture des versions GitHub, sans accès au DOM |
| `src/scripts` | l'écran qui change de forme, les boutons de téléchargement |
| `src/assets/screens` | captures de l'application |
| `tests` | tests unitaires et de navigateur |

## Choix

Une pièce noire, et la lumière vient des écrans. Un seul moment fort à l'ouverture (l'anneau du logo
allume la télé) et un seul au défilement (le même écran devient télé, PC, tablette, téléphone). Ni 3D ni
bibliothèque d'animation : du CSS et un petit script. Sans JavaScript, sur un écran très bas ou avec les
animations réduites, les quatre appareils sont simplement empilés.

Les licences des deux polices sont publiées dans `public/licences.txt` : la compléter à chaque nouvelle
dépendance envoyée au navigateur.

## Versions et téléchargements

Rien n'est écrit en dur. Le navigateur lit
`api.github.com/repos/Darkainz/DarkFlix-TV/releases` et garde la réponse dix minutes. Seuls
`DarkFlix-TV-<version>.apk` et `darkflix-<version>-win-x64-nsis.exe` sont proposés, avec des liens
limités aux Releases du dépôt. Si GitHub ne répond pas, ou si un fichier manque, le bouton mène à la page
des versions et la page le dit.

Si le nom d'un fichier publié change, mettre à jour `ASSET_NAMES` dans `src/lib/releases.ts`.

## Captures

Les images de `src/assets/screens` viennent de l'application réelle. Les affiches et images de films et de
séries appartiennent à leurs ayants droit ; les vérifier avant toute mise en ligne. Certains résumés y sont
en anglais (catalogue sans jeton TMDB).

## Mise en ligne

Publier le contenu de `dist/` chez n'importe quel hébergeur statique (GitHub Pages, Cloudflare Pages,
Netlify, Vercel). Deux variables facultatives au moment de construire :

- `SITE_URL` : l'adresse publique, pour le lien canonique et l'aperçu de partage (Open Graph) ;
- `SITE_BASE` : le sous-chemin, par exemple `/DarkFlix-TV/` sur GitHub Pages.

Sans `SITE_URL`, aucune adresse n'est inventée et ces balises sont absentes.

## Versions embarquées

`npm run build` lance d’abord `scripts/snapshot.mjs`, qui écrit les dernières versions publiées dans `src/data/releases.json`.
Les boutons portent ainsi le fichier, la version et la taille même si GitHub ne répond pas au visiteur. Si la requête échoue,
le dernier instantané est conservé. Il faut reconstruire le site après chaque nouvelle version pour l’actualiser ;
`GITHUB_TOKEN` évite la limite de requêtes anonymes.

## Vercel

Importer le dépôt avec **Root Directory** = `website` ; Vercel reconnaît Astro (`npm run build`, dossier `dist`).
L’adresse canonique et l’image de partage suivent automatiquement l’adresse du projet ; `SITE_URL` la remplace au besoin.
