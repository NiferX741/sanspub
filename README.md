# SansPub

Bloqueur de publicités pour Android, prévu pour un Redmi Note 14 sous HyperOS 3 / Android 16. L'application installe un VPN local qui ne voit que le DNS : si le nom est un domaine publicitaire, elle répond que l'adresse est vide. Le reste de la connexion (pages, vidéos, applis) ne passe pas par SansPub.

L'APK signé est `SansPub-1.0.0.apk`.

## Installer sur le Redmi

1. Copie `SansPub-1.0.0.apk` sur le téléphone.
2. Ouvre-le. Si HyperOS refuse : Paramètres → Applications → Autorisations spéciales → Installer des applications inconnues, puis autorise l'appli qui a reçu le fichier (Fichiers ou Chrome).
3. Ouvre SansPub, appuie sur **Activer la protection**, et accepte la demande de connexion VPN.
4. Appuie sur **Ne pas optimiser la batterie**. Dans la fiche HyperOS, mets **Aucune restriction**.
5. DNS privé : **Désactivé**. Le bouton de l'appli ouvre l'écran, sinon Paramètres → Réseau et internet → DNS privé.
6. Ne coche pas **Bloquer les connexions sans VPN**. SansPub ne transporte que le DNS ; cette option couperait internet.
7. Pour que ça reprenne après un redémarrage : Paramètres → Réseau et internet → VPN → SansPub → Toujours actif. Sans l'option de blocage ci-dessus.
8. Pubs dessinées par HyperOS : le bouton **Ouvrir l'appli pubs Xiaomi** mène à `msa`. Désactive-la si le système le propose.

Une tuile SansPub est disponible dans les réglages rapides.

## Ce que ça bloque, et ce que ça ne bloque pas

Bloqué : bannières, pisteurs et une grande partie des pubs dans les applis et les sites, y compris beaucoup d'appels publicitaires Xiaomi (`ad.xiaomi.com`, `tracking.miui.com`, statistiques MIUI).

Pas bloqué : les pubs servies par le même nom que la vidéo ou la page (YouTube, certains fils). Aucun filtre DNS ne peut les séparer du contenu. Les pubs déjà dessinées dans une appli système, sans demande réseau, restent aussi.

Le téléphone continue d'ouvrir Google, YouTube, le Play Store, le compte Xiaomi et les mises à jour : ces domaines sont exclus même s'ils figurent dans une liste.

## Résolveur

Par défaut les requêtes qui ne sont pas des pubs partent vers Cloudflare (`1.1.1.1`). Quad9 et AdGuard DNS sont au choix. AdGuard en bloque encore, sur leurs serveurs : ils voient alors ces requêtes. SansPub n'enregistre aucun historique.

## Recompiler

Java 21 et le SDK Android 36.

```bash
echo "sdk.dir=$HOME/android-sdk" > local.properties
./gradlew test assembleDebug
```

L'APK debug est `app/build/outputs/apk/debug/app-debug.apk`. Pour signer une release, place `release.keystore` et `keystore.properties` à la racine du projet, en local : ils ne sont pas dans le dépôt. L'APK déjà signé à installer est `SansPub-1.0.0.apk`.

La liste embarquée vient de [StevenBlack/hosts](https://github.com/StevenBlack/hosts) (MIT, voir `third_party/StevenBlack-hosts-LICENSE.txt`), plus `app/src/main/assets/extra-block.txt`.
