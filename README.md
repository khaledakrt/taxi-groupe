# Taxi Groupe TN

App Android (Kotlin) — taxis collectifs en Tunisie, GPS en temps réel filtré par ville.

## Carte gratuite

**OpenStreetMap** (Leaflet) — rues + noms, **sans Google**, **sans carte bancaire**, **sans clé API**.

## Admin web (hors app)

```powershell
cd D:\VMs\Application\taxi-groupe\admin-web
.\serve.ps1
```

→ http://127.0.0.1:8787  

Exporter JSON → `app/src/main/assets/catalog.json` → rebuild.

## Build

```powershell
cd D:\VMs\Application\taxi-groupe
.\setup.ps1 build
.\.tools\android-sdk\platform-tools\adb.exe install -r app\build\outputs\apk\debug\app-debug.apk
```

## Fonctions

- Usager : carte de sa ville, lignes collées aux rues, taxis en live
- Chauffeur : choisit une ligne puis partage GPS
- Hors ville grisé
