/**
 * The site's texts. Every claim here is checked against the app (README, strings, sources);
 * nothing experimental is listed.
 */
import type { ImageMetadata } from 'astro';
import tabletHome from '../assets/screens/tablette-accueil.jpg';
import phoneHome from '../assets/screens/telephone-accueil.jpg';
import phonePlayer from '../assets/screens/telephone-lecteur.jpg';
import phoneSearch from '../assets/screens/telephone-recherche.jpg';
import phoneSources from '../assets/screens/telephone-sources.jpg';
import tvDetails from '../assets/screens/tv-fiche.jpg';
import tvHome from '../assets/screens/tv-home.jpg';
import tvRemote from '../assets/screens/tv-telecommande.jpg';
import winHome from '../assets/screens/windows-accueil.jpg';
import winMovie from '../assets/screens/windows-fiche-film.jpg';
import winSeriesDetails from '../assets/screens/windows-fiche-serie.jpg';
import winFilms from '../assets/screens/windows-films.jpg';
import winPlayback from '../assets/screens/windows-reglages-lecture.jpg';
import winSeries from '../assets/screens/windows-series.jpg';

export const screens = { tvHome, winHome, tabletHome, phoneHome };

export interface Shot {
  image: ImageMetadata;
  alt: string;
}

const alt = {
  tvHome: 'Accueil sur Android TV : titre à la une, boutons Lecture, Ma liste et Détails, rangée Tendances.',
  winHome: 'Accueil sur Windows : menu latéral, titre à la une et rangée Tendances.',
  tabletHome: 'Accueil sur tablette : navigation en haut, titre à la une et rangée Reprendre avec 1 h 34 restantes.',
  phoneHome: 'Accueil sur téléphone : titre à la une, rangées Reprendre et Tendances, navigation en bas.',
  phoneSearch: 'Recherche sur téléphone : filtres par type et résultats pour « night of the living dead ».',
  phoneSources: 'Choix de la source : bouton « Lecture auto » et lecteurs disponibles pour un film du domaine public.',
  phonePlayer: 'Lecteur en plein écran sur un film du domaine public, avec la barre de progression et les commandes.',
};

export interface Feature {
  title: string;
  text: string;
  shot: Shot;
}

export const features: Feature[] = [
  {
    title: 'Un catalogue à parcourir',
    text: 'L’accueil met un titre à la une, puis range les tendances et les nouveautés. Films, séries et animés ont chacun leur page. Chaque fiche réunit le résumé, la distribution et, pour les séries, les saisons et les épisodes.',
    shot: { image: winSeries, alt: 'La page Séries de DarkFlix sur Windows : une grille d’affiches avec leur année.' },
  },
  {
    title: 'Une seule recherche',
    text: 'Les résultats arrivent au fur et à mesure et un même titre n’apparaît qu’une fois. Des filtres séparent les films, les séries, les animés, les documentaires et les dessins animés.',
    shot: { image: phoneSearch, alt: alt.phoneSearch },
  },
  {
    title: 'La source de votre choix',
    text: 'Les sources s’activent ou se désactivent dans les réglages. « Lecture auto » choisit un lecteur pour vous ; vous pouvez aussi le choisir vous-même et en changer pendant la lecture. Sur Windows, les lecteurs web proposent le choix du serveur dans leur propre page.',
    shot: { image: phoneSources, alt: alt.phoneSources },
  },
  {
    title: 'Un lecteur sans détour',
    text: 'Pause, sauts de quelques secondes, épisode suivant, pistes audio, sous-titres, vitesse et qualité : le lecteur affiche les réglages que le flux permet. Avec un lecteur web, certains réglages se font dans sa page, quand elle les propose. Les animés existent en version française ou originale sous-titrée selon la source.',
    shot: { image: phonePlayer, alt: alt.phonePlayer },
  },
  {
    title: 'Reprendre là où vous étiez',
    text: 'La progression est enregistrée sur l’appareil. La rangée « Reprendre » indique le temps restant, « Ma liste » garde vos favoris et l’historique ce que vous avez regardé.',
    shot: { image: tabletHome, alt: alt.tabletHome },
  },
];

export interface Device {
  id: 'tv' | 'phone' | 'tablet' | 'windows';
  tab: string;
  title: string;
  text: string;
  controls: string[];
  platform: 'android' | 'windows';
  requirement: string;
  shot: Shot;
}

export const devices: Device[] = [
  {
    id: 'tv',
    tab: 'Télé',
    title: 'Android TV et Google TV',
    text: 'Tous les écrans se parcourent à la télécommande, avec un halo bien visible sur l’élément sélectionné.',
    controls: ['Croix directionnelle pour se déplacer', 'OK pour ouvrir ou mettre en pause', 'Retour pour revenir à l’écran précédent'],
    platform: 'android',
    requirement: 'Android 6.0 ou plus récent.',
    shot: { image: tvHome, alt: alt.tvHome },
  },
  {
    id: 'phone',
    tab: 'Téléphone',
    title: 'Téléphones Android',
    text: 'Le même APK passe à une navigation en bas d’écran et à des commandes tactiles.',
    controls: ['Barre de navigation en bas', 'Commandes tactiles dans le lecteur', 'Lecture en plein écran'],
    platform: 'android',
    requirement: 'Android 6.0 ou plus récent.',
    shot: { image: phoneHome, alt: alt.phoneHome },
  },
  {
    id: 'tablet',
    tab: 'Tablette',
    title: 'Tablettes Android',
    text: 'La mise en page s’élargit : navigation en haut, grandes affiches et plus de titres par rangée.',
    controls: ['Navigation par onglets en haut', 'Grilles adaptées à la largeur', 'Commandes tactiles'],
    platform: 'android',
    requirement: 'Android 6.0 ou plus récent.',
    shot: { image: tabletHome, alt: alt.tabletHome },
  },
  {
    id: 'windows',
    tab: 'PC Windows',
    title: 'Windows 10 et 11',
    text: 'Une application de bureau avec son menu latéral, pensée pour la souris et le clavier.',
    controls: [
      'Espace : lecture ou pause',
      'Flèches gauche et droite : reculer ou avancer',
      'F : plein écran, M : couper le son',
      'N : épisode suivant, S : changer de source',
    ],
    platform: 'windows',
    requirement: 'Version 64 bits. Certains lecteurs utilisent Microsoft Edge WebView2, déjà présent sur Windows 11.',
    shot: { image: winHome, alt: alt.winHome },
  },
];

export interface GalleryShot extends Shot {
  caption: string;
}

export const gallery: GalleryShot[] = [
  { image: tvHome, caption: 'Accueil, Android TV', alt: alt.tvHome },
  { image: tvRemote, caption: 'Navigation à la télécommande, Android TV', alt: 'Rangées Tendances et Nouveautés sur Android TV, la première affiche entourée du halo de sélection.' },
  { image: tvDetails, caption: 'Fiche d’une série, Android TV', alt: 'Fiche d’une série animée : résumé, genres, boutons Lecture, Ma liste et Épisodes.' },
  { image: winHome, caption: 'Accueil, Windows', alt: alt.winHome },
  { image: winFilms, caption: 'Films, Windows', alt: 'La page Films sur Windows : une grille d’affiches.' },
  { image: winMovie, caption: 'Fiche d’un film, Windows', alt: 'Fiche d’un film : résumé, boutons Lecture et Ma liste, distribution.' },
  { image: winSeriesDetails, caption: 'Fiche d’une série, Windows', alt: 'Fiche d’une série : boutons Lecture, Épisodes et Ma liste, distribution.' },
  { image: winPlayback, caption: 'Réglages de lecture, Windows', alt: 'Réglages de lecture : épisode suivant automatique, langue audio, sous-titres, qualité et durée des sauts.' },
  { image: tabletHome, caption: 'Accueil, tablette', alt: alt.tabletHome },
  { image: phoneHome, caption: 'Accueil, téléphone', alt: alt.phoneHome },
  { image: phoneSearch, caption: 'Recherche, téléphone', alt: alt.phoneSearch },
  { image: phoneSources, caption: 'Choix de la source, téléphone', alt: alt.phoneSources },
  { image: phonePlayer, caption: 'Lecteur, téléphone', alt: alt.phonePlayer },
];
