# Notes (MyOwn)

[![CI](https://github.com/Pavliin/myown-notes/actions/workflows/ci.yml/badge.svg)](https://github.com/Pavliin/myown-notes/actions/workflows/ci.yml)

Appli Android de notes pour **Nextcloud**, conçue dans le cadre de [MyOwn](https://github.com/Pavliin/MyOwn) : les notes sont les fichiers Markdown du dossier de l'appli Notes (`Notes/` par défaut), lus et écrits en WebDAV. Elles restent donc lisibles et modifiables dans Notes et Fichiers sur le web.

**Nextcloud uniquement** : l'appli s'appuie sur des fonctions propres à Nextcloud (dossier et réglages de l'appli Notes, partage, recherche de comptes). Elle ne fonctionne pas avec un autre serveur WebDAV.

- **Aperçu Markdown** avec **cases à cocher cliquables** ; **édition** avec barre d'outils (case, liste, titre, gras, italique, barré, citation, code, lien, indentation). Entrée prolonge une liste ou une liste de cases ; Entrée sur un élément vide termine la liste.
- **Étiquettes** dans un en-tête YAML (`tags: [courses, maison]`), affichées en **onglets**. Onglets automatiques (les 8 étiquettes les plus utilisées) ou choisis dans les réglages.
- **Partage** avec un compte ou un groupe, en **lecture seule** ou en **modification**. Les notes partagées avec moi apparaissent dans l'onglet « Partagées », avec leur propriétaire. Une note en lecture seule ne s'édite pas.
- **Suivre une note** (liste de courses partagée) : notification quand quelqu'un d'autre la modifie, et lignes changées surlignées à l'ouverture.
  - Vérification toutes les 15 s quand la note est ouverte, toutes les 20 s quand l'appli est ouverte, toutes les 15 min sinon.
  - Le **suivi en direct** (menu de la note) vérifie toutes les 20 s même écran éteint, avec une notification permanente ; il s'arrête seul au bout de 3 h.
  - Ce n'est pas du temps réel (Nextcloud ne pousse rien aux applis tierces), mais le délai est d'environ une demi-minute.
- Modifications concurrentes fusionnées ligne à ligne (deux personnes qui ajoutent chacune un article gardent les deux).
- Recherche, favoris, grille ou liste, tri, hors ligne d'abord, thème sombre par défaut et couleurs du téléphone.

## Construire

Ce dépôt se construit avec la bibliothèque commune clonée à côté :

```text
Workspace/
├── myown-android-core/
└── myown-notes/
```

Pré-requis : JDK 17 et SDK Android (plateforme 35). Créer `local.properties` avec `sdk.dir=/chemin/vers/Android/Sdk`.

```bash
./gradlew :app:testDebugUnitTest      # tests
./gradlew :app:assembleRelease        # APK dans app/build/outputs/apk/release/
adb install -r app/build/outputs/apk/release/app-release.apk
```

L'APK de release est pour l'instant signé avec la clé de débogage : il s'installe tel quel, mais une vraie clé de publication sera nécessaire avant toute diffusion (et pour mettre à jour sans désinstaller une fois la clé changée).

## Connexion

Au premier lancement : adresse du Nextcloud, puis connexion dans le navigateur (SSO compris). Nextcloud crée un mot de passe d'appli propre à l'appli, révocable dans Paramètres → Sécurité. À défaut, on peut saisir un mot de passe d'appli créé à la main.

## Licence

AGPL-3.0.
