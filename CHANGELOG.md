# Journal des versions

Toutes les évolutions notables de l'appli. Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), versions [SemVer](https://semver.org/lang/fr/).
La section « Non publié » sert de notes de version : `scripts/release.sh` la reprend pour les stores (500 caractères au plus), en français puis, après une ligne `<!-- en -->`, en anglais.

## [Non publié]

## [0.3.0] - 2026-12-29

- Widget d'une note, avec cases à cocher et suivi en direct.
- Partager un texte ou une page crée une note. Raccourci « Nouvelle note ».
- Dossiers affichés, filtrables, et une note peut y être rangée.
- Tableaux et images affichés, images visibles hors ligne.
- Une icône marque les notes pas encore envoyées. Rien n'est perdu pendant la synchro.
- Favoris hors ligne, suppression annulable après l'envoi.
- Recherche sans accents, tri dans les deux sens, cases à décocher d'un coup.

<!-- en -->

- Widget for a note, with boxes to tick and live follow.
- Sharing text or a page creates a note. "New note" shortcut.
- Folders are shown and filterable, and notes can be moved to one.
- Tables and images are displayed; images stay visible offline.
- An icon marks notes not sent yet. Nothing is lost during sync.
- Offline favourites; deletion can be undone after sending.
- Search ignores accents, sort both ways, uncheck all boxes at once.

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
