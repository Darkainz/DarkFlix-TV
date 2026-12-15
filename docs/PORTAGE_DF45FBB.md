# Portage du commit `df45fbb` dans DarkFlix TV

Le commit `df45fbb` (« feat: improve multi-type search and playback routing », branche locale `unrealdark444-bot-kitsu-anime-sources`, 45 fichiers) a été écrit sur le code LiliWatch d'origine : package `com.liliwatch.tv`, sans système de providers. Les deux bases ont divergé, donc il n'a pas été fusionné. Son **comportement** a été repris dans l'architecture DarkFlix, avec des tests adaptés. La branche d'origine n'est pas modifiée et n'est pas poussée.

## Ce qui a été repris

| Dans `df45fbb` | Dans DarkFlix TV | Remarques |
|---|---|---|
| `TmdbTokenStore` : jeton TMDB chiffré (AES-GCM, Android Keystore) | `core/SecretCipher`, `SecretBox`, `KeystoreSecretBox` et `SharedPreferencesProviderSettings` | Généralisé : tout champ `secret` d'une source est chiffré (jeton TMDB, clé d'API Jellyfin). Les valeurs en clair héritées sont rechiffrées. Une valeur illisible est considérée comme absente. |
| Jeton absent de l'APK | `BuildConfig.TMDB_READ_ACCESS_TOKEN` supprimé | Le jeton se saisit dans l'application. `TmdbMetadataProvider` (vignettes d'Anime-Sama) le relit à chaque appel. |
| `TmdbFirstLaunchSetupScreen`, `TmdbTokenConfigurationPanel` | `ui/setup/` et carte TMDB des Réglages | Écran affiché une seule fois, « Continuer sans TMDB », jeton jamais affiché, « Supprimer le jeton » avec confirmation. |
| Choix du synopsis (`SynopsisSelectionTest`) | `provider/SynopsisSelector` utilisé par `MediaMerger` | Écarte les textes vides ou génériques, préfère le français à qualité comparable. `Media.synopsisLanguage` (additif). |
| Repli de l'aperçu TMDB en anglais | `TmdbProvider.details` | Une seule requête de repli, seulement quand l'aperçu français est vide. |
| Erreur d'authentification TMDB distincte | `ProviderError.Unauthorized` | La recherche affiche « TMDB : jeton refusé ou invalide » sans masquer les résultats des autres sources. |
| Annulation et dédoublonnage (`MultiSearchRepositoryTest`) | Tests sur `SearchViewModel` et `ProviderManager.search` | Ces comportements existaient déjà : seuls les tests ont été ajoutés. |
| Durcissement d'`AnimeSamaHttpClient` | `data/catalog/AnimeSamaHttpClient`, `core/HostClassifier`, `core/SafeDns` | Alias officiels ramenés à l'hôte actif, redirections suivies seulement vers l'allow-list, HTTPS exigé, protection DNS. L'espacement de 3 s est conservé. |
| `PlaybackInteraction` (touches du lecteur) | `ui/player/PlaybackInteraction` | Avance de 10 s accélérée à la touche maintenue, OK = pause, haut/bas = commandes, Retour ferme le panneau puis quitte. |

## Ce qui n'a pas été repris

- **StreamBert** : la liste de dix sites tiers de lecture intégrée (VidSrc, Vidfast, Vidlove, Aether, Vidrift, Vidnest, DeVideoSrc, Frembed, KinoHub, HiAnime) et l'écran WebView associé. Ces sites diffusent films et séries sans licence ; DarkFlix n'en fait pas une source.
- `ExternalPlayerAdBlocker`, `AniListIdentityProvider` et `KinopoiskIdentityProvider`, qui ne servent qu'à ces sources.
- La liste fixe d'hôtes de lecteurs d'Anime-Sama : l'allow-list est calculée à partir de l'hôte d'embed renvoyé par le site, de ses sous-domaines et des hôtes officiels, en HTTPS, sans hôte local. Elle est donc moins stricte qu'une liste figée.
- Les anciens écrans (accueil, fiche, épisodes, Media3) : DarkFlix a ses propres écrans, déjà remplacés par ViewModels.

## Changements de comportement à connaître

- Retour dans le lecteur quitte directement s'il n'y a pas de panneau ouvert (avant : masquait d'abord les commandes).
- Si la page d'embed d'Anime-Sama est refusée ou échoue, le lecteur reçoit l'URL de l'embed au lieu d'une erreur.
- Les noms d'hôte sans point (par exemple `https://cdn/`) et les hôtes dont le dernier label est numérique sont refusés pour les URL d'Anime-Sama. Côté Jellyfin, ils sont au contraire acceptés en HTTP, ainsi que les adresses privées et Tailscale (`100.64.0.0/10`).
- Les caches de recherche et de catalogue passent en `v3`, celui de TMDB en `v2` : les anciens synopsis ne sont pas servis.

## Vérifié sur la TV (modèle G07)

Écran de premier lancement, enregistrement et suppression du jeton, note « jeton refusé », recherche « one piece » (série rattachée à Anime-Sama), fiche, épisodes, liste des lecteurs et chargement du lecteur web, lecture d'un film d'Internet Archive (saut, pause, Retour), « Continuer à regarder ».

## Non vérifié

Le comportement du Keystore sur d'autres appareils, l'accélération réelle à la touche maintenue, le passage d'un épisode au suivant dans le lecteur natif (aucune source de séries à flux direct n'est configurée), et SafeDns sur le DNS d'autres réseaux.
