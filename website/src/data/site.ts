/** The site's texts and pictures. Every claim here is checked against the app; nothing experimental is listed. */
import type { ImageMetadata } from 'astro';

// Captures of the real application.
const files = import.meta.glob<ImageMetadata>('../assets/screens/*.jpg', { eager: true, import: 'default' });
const pictures = Object.fromEntries(Object.entries(files).map(([path, image]) => [path.replace(/^.*\/|\.jpg$/g, ''), image]));

function shot(name: string): ImageMetadata {
  const image = pictures[name];
  if (!image) throw new Error(`Missing capture: src/assets/screens/${name}.jpg`);
  return image;
}

export const home = {
  image: shot('tv-home'),
  alt: 'L’accueil de DarkFlix sur une télé : un titre à la une et des rangées d’affiches.',
};

export const shapes = [
  {
    id: 'tv',
    name: 'Télé',
    title: 'Au salon',
    text: 'Sur Android TV et Google TV, tout se fait à la télécommande, avec un halo bien visible sur l’élément choisi.',
    needs: 'Android 6.0 ou plus récent',
    image: shot('tv-fiche'),
    alt: 'La fiche d’une série dans DarkFlix sur une télé : résumé en français, boutons Lecture, Ma liste et Épisodes.',
  },
  {
    id: 'pc',
    name: 'PC',
    title: 'Au bureau',
    text: 'Sous Windows, un menu latéral, la souris et le clavier. Espace met en pause, F passe en plein écran, S change de source.',
    needs: 'Windows 10 ou 11, 64 bits',
    image: shot('windows-accueil'),
    alt: 'L’accueil de DarkFlix sur Windows, avec son menu latéral.',
  },
  {
    id: 'tablette',
    name: 'Tablette',
    title: 'Sur le canapé',
    text: 'La mise en page s’élargit : navigation en haut, grandes affiches et davantage de titres par rangée.',
    needs: 'Android 6.0 ou plus récent',
    image: shot('tablette-accueil'),
    alt: 'L’accueil de DarkFlix sur une tablette.',
  },
  {
    id: 'telephone',
    name: 'Téléphone',
    title: 'Dans la poche',
    text: 'Le même APK passe à une navigation en bas d’écran et à des commandes tactiles.',
    needs: 'Android 6.0 ou plus récent',
    image: shot('telephone-accueil'),
    alt: 'L’accueil de DarkFlix sur un téléphone.',
  },
];

export const movie = {
  image: shot('windows-fiche-film'),
  alt: 'La fiche d’une série dans DarkFlix sur Windows : résumé en français, boutons Lecture, Épisodes et Ma liste.',
};

export const sources = {
  image: shot('telephone-sources'),
  alt: 'Le choix de la source sur téléphone : bouton « Lecture auto » et lecteurs disponibles pour un film du domaine public.',
};

export const qualities = [
  {
    title: 'La source que vous voulez',
    text: '« Lecture auto » choisit pour vous. Vous pouvez aussi choisir vous-même, et changer pendant la lecture.',
  },
  {
    title: 'Là où vous vous étiez arrêté',
    text: 'La progression reste sur l’appareil. La rangée de reprise (« Reprendre », ou « Continuer » sur PC) indique le temps restant, « Ma liste » garde vos favoris.',
  },
  {
    title: 'Une seule recherche',
    text: 'Films, séries et animés ensemble. Un même titre n’apparaît qu’une fois.',
  },
  {
    title: 'À jour sans y penser',
    text: 'L’application cherche les nouvelles versions, les vérifie, puis vous demande avant d’installer.',
  },
];
