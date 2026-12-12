# Télécommande Mi TV (Bluetooth)

Le téléphone se fait passer pour une télécommande/clavier Bluetooth. Rien à installer sur la TV.
Téléphone Android 9 ou plus récent.

## Obtenir l'APK sans ordinateur puissant (GitHub)
1. Crée un compte sur github.com, puis un nouveau dépôt (New repository).
2. « Add file › Upload files » : envoie TOUT le contenu de ce dossier (y compris `.github`).
3. Onglet **Actions** : la compilation « Build APK » démarre (≈ 5 min).
4. Ouvre la compilation terminée › section **Artifacts** › télécharge `MiTvRemote-apk` (zip contenant `app-debug.apk`).

## Ou avec Android Studio
File › Open › ce dossier › Build › Build APK(s).

## Premier appairage
1. Ouvre l'appli, accepte les autorisations Bluetooth.
2. Appuie sur « Rendre visible ».
3. Sur la TV : Paramètres › Télécommandes et accessoires › Ajouter un accessoire › choisis ton téléphone.
4. Ensuite l'appli se reconnecte seule (sinon « Connecter à la TV »).
