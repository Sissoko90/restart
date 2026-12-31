# Routage routier — Valhalla (geo-service)

Ce dossier porte le moteur de routage qui donne à geo-service des **itinéraires
et des matrices distance/temps sur la route**, à la place de la ligne droite.

## Où ça se branche

```
delivery-service ─ ClientGeo ─▶ geo-service ─ ValhallaAdapter ─▶ Valhalla (:8002)
   (dispatch, suivi)              (port RoutingProvider)            (graphe OSM)
                                         │
                                         └─ panne/absent ⇒ repli HAVERSINE (ligne droite)
```

- Le moteur est **optionnel** : tant que `ROUTAGE_VALHALLA_URL` est vide, ou que
  Valhalla est en panne, geo répond en ligne droite. Le routage **assiste**, il
  n'est jamais sur le chemin de l'argent (le frais facturé vient des zones).
- geo distingue les deux dans sa réponse : `source = "VALHALLA"` (routé) ou
  `"HAVERSINE"` (ligne droite).

## Pourquoi Valhalla (et pas OSRM / pgRouting)

- L'adaptateur `ValhallaAdapter` **existe déjà** et est testé (disjoncteur,
  délai, décodage de polyligne, repli). Un autre moteur = un autre adaptateur à
  écrire, pour aucun gain ici.
- Valhalla porte **son propre graphe OSM** : le routage ne touche pas la base.
  `geo-postgis` reste réservé à la géométrie des zones (`ST_Contains`).

## Mise en route

```bash
# 1. Télécharger un extrait OSM (Mali par défaut ; relancer par pays au besoin)
./scripts/provision-valhalla.sh
# ./scripts/provision-valhalla.sh https://download.geofabrik.de/africa/senegal-latest.osm.pbf

# 2. Bâtir les tuiles et démarrer (le PREMIER up construit le graphe — c'est long)
docker compose -f docker-compose-minimal.yml up -d valhalla
docker logs -f valhalla          # suivre la construction
curl http://localhost:8002/status

# 3. Brancher geo — dans .env :
#    ROUTAGE_VALHALLA_URL=http://localhost:8002
# 4. Prise en compte à chaud (ValhallaAdapter est @RefreshScope) :
curl -X POST http://localhost:8084/actuator/refresh
```

## Ce qui est versionné (et ce qui ne l'est pas)

- **Versionné** : la définition du service (`docker-compose-minimal.yml`), le
  script de provisionnement, ce README, le `.gitkeep`.
- **Ignoré** (`.gitignore`) : `custom_files/*.osm.pbf` et les tuiles bâties —
  plusieurs Go, propres à la machine. Chaque poste provisionne les siens.

## Vérifier que le routage est réel

```bash
curl -s "http://localhost:8084/internal/geo/itineraire?origLat=12.63&origLng=-8.00&destLat=12.65&destLng=-7.98" \
  -H "X-Internal-Secret: <secret>" | grep -o '"source":"[A-Z]*"'
# "source":"VALHALLA"  ⇒ routé   |   "source":"HAVERSINE"  ⇒ repli ligne droite
```
