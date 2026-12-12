# Admin web — Taxi Groupe

Interface **web** pour ouvrir des villes et ajouter des lignes (hors application Android).

## Lancer

```powershell
cd D:\VMs\Application\taxi-groupe\admin-web
.\serve.ps1
```

Ouvre [http://127.0.0.1:8787](http://127.0.0.1:8787).

## Fonctions

- Carte OpenStreetMap (rues + noms)
- Ouvrir une ville (bbox autour du centre)
- Tracer une ligne en cliquant sur la carte
- Exporter / importer `taxi_groupe_catalog.json`

## Lien avec l’app

1. Exporte le JSON depuis l’admin
2. Place-le dans `app/src/main/assets/catalog.json`
3. Rebuild l’app — le catalogue est rechargé

Plus tard : brancher Firebase pour synchroniser admin ↔ app en direct.
