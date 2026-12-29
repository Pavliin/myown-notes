# Journal des versions

Toutes les évolutions notables de l'appli. Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), versions [SemVer](https://semver.org/lang/fr/).
La section « Non publié » sert de notes de version : `scripts/release.sh` la reprend pour les stores (500 caractères au plus), en français puis, après une ligne `<!-- en -->`, en anglais.

## [Non publié]

- Ranger une note dans un dossier, même hors ligne.
- Une icône marque les notes pas encore envoyées ; un message dit pourquoi un envoi échoue.
- Favoris changés hors ligne gardés, suppression annulable même après l'envoi.
- Une note n'en remplace jamais une autre du même nom, et une saisie pendant la synchro n'est plus perdue.
- Recherche sans accents, tri dans les deux sens, cases à décocher ou retirer d'un coup.

<!-- en -->

- Move a note to a folder, even offline.
- An icon marks notes not sent yet; a message says why sending fails.
- Favourites changed offline are kept; deletion can be undone even after sending.
- A note never replaces another with the same name, and text typed during sync is no longer lost.
- Search ignores accents, sort both ways, uncheck or remove ticked boxes at once.

## [0.2.0] - 2026-12-18

- Interface en anglais : elle s'affiche en anglais quand le téléphone n'est pas réglé en français.
- Le bandeau des lignes modifiées depuis la dernière visite est de nouveau mis en évidence.

<!-- en -->

- English interface: shown in English when the phone is not set to French.
- The "lines changed since your last visit" banner is highlighted again.

## [0.1.0] - 2026-12-17

Première version publique.

- Notes Markdown de l'appli Notes de Nextcloud, aperçu avec cases à cocher cliquables.
- Étiquettes en onglets, recherche, favoris.
- Partage en lecture ou en modification, suivi des notes partagées (listes de courses).
- Fonctionne hors ligne, fusion ligne à ligne des modifications concurrentes.
