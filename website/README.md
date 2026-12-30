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
| `src/data/site.ts` | textes des fonctionnalités, des appareils et de la galerie |
| `src/lib` | lecture des versions et choix du niveau de 3D, sans accès au DOM |
| `src/scripts` | ce qui anime la page dans le navigateur |
| `src/scene` | la scène three.js |
| `src/assets/screens` | captures de l'application |
| `tests` | tests unitaires et de navigateur |

## Choix techniques

- **Astro** produit du HTML complet : le site se lit et se télécharge sans JavaScript.
- **TypeScript** pour la lecture des réponses de GitHub, qui viennent de l'extérieur.
- **three.js** seul, chargé après la page, pour quatre écrans en volume. Pas de modèle 3D à télécharger.
- Aucune bibliothèque d'interface ni d'animation.

Les licences de three.js et des deux polices sont publiées dans `public/licences.txt` : la compléter à chaque
nouvelle dépendance envoyée au navigateur.

## Versions et téléchargements

Rien n'est écrit en dur. Le navigateur lit
`api.github.com/repos/Darkainz/DarkFlix-TV/releases` et garde la réponse dix minutes. Seuls
`DarkFlix-TV-<version>.apk` et `darkflix-<version>-win-x64-nsis.exe` sont proposés, avec des liens
limités aux Releases du dépôt. Si GitHub ne répond pas, ou si un fichier manque, le bouton mène à la page
des versions et la page le dit.

Si le nom d'un fichier publié change, mettre à jour `ASSET_NAMES` dans `src/lib/releases.ts`.

## 3D

Quatre niveaux, choisis selon l'appareil : `full`, `lite` (mobile, machine modeste), `still` (mouvement
réduit) et `off` (pas de WebGL, économie de données), où une image fixe remplace la scène. Pour forcer un
niveau : `?3d=full`, `?3d=lite`, `?3d=still` ou `?3d=off`.

## Captures

Les images de `src/assets/screens` viennent de l'application réelle. Il manque le lecteur, les sources et
la recherche sur télé et sur Windows : ces écrans sont montrés depuis un téléphone. Les affiches et images
de films et de séries appartiennent à leurs ayants droit ; les vérifier avant toute mise en ligne.

## Mise en ligne

Publier le contenu de `dist/` chez n'importe quel hébergeur statique (GitHub Pages, Cloudflare Pages,
Netlify, Vercel). Deux variables facultatives au moment de construire :

- `SITE_URL` : l'adresse publique, pour le lien canonique et l'aperçu de partage (Open Graph) ;
- `SITE_BASE` : le sous-chemin, par exemple `/DarkFlix-TV/` sur GitHub Pages.

Sans `SITE_URL`, aucune adresse n'est inventée et ces balises sont absentes.
