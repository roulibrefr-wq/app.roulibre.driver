# Roulibre Chauffeur — appli Android (app.roulibre.driver)

Appli hybride : les écrans sont ceux du site **chauffeur.roulibre.app** (toute amélioration du site
arrive dans l'appli sans mise à jour), et le téléphone ajoute :

- **sonnerie en boucle des demandes de course**, appli fermée ou téléphone verrouillé (Firebase) ;
- **GPS en arrière-plan** quand le chauffeur est « en service » (notification « Vous êtes en service ») ;
- appareil photo et fichiers pour les documents et photos du véhicule ;
- micro pour les appels internet avec le client ;
- liens externes (Waze, Google Maps, téléphone, Stripe, connexion Google) ouverts hors de l'appli.

## Fabrication automatique (GitHub Actions)

À chaque envoi sur `main`, GitHub fabrique l'appli : onglet **Actions** > dernière exécution >
**Artifacts** > `roulibre-chauffeur-N` (fichier `.aab` pour le Play Store, `.apk` pour essayer sur un téléphone).

Secrets à créer dans **Settings > Secrets and variables > Actions** :

| Secret | Contenu |
|---|---|
| `GOOGLE_SERVICES_JSON` | contenu du fichier `google-services.json` de Firebase (appli Android `app.roulibre.driver`) |
| `KEYSTORE_BASE64` | clé de signature, encodée en base64 |
| `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` | mots de passe et alias de la clé |

Sans clé de signature, seule une APK d'essai est fabriquée.

## Fonctions du téléphone pour le site (`window.RoulibreNative`)

`isApp()`, `version()`, `fcmToken()`, `startTracking(url, anonKey, accessToken)`, `updateSession(accessToken)`,
`stopTracking()`, `cancelRide(rideId)`, `notificationsEnabled()`, `openNotificationSettings()`, `openBatterySettings()`.
Événements envoyés au site : `roulibre:fcm` (nouvel identifiant Firebase), `roulibre:resume` (retour au premier plan).
