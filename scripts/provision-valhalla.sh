#!/usr/bin/env bash
# ==========================================================
# Provisionne les donnees routieres de Valhalla (geo-service).
# ==========================================================
# POURQUOI UN SCRIPT, ET NON DES DONNEES DANS L'IMAGE
# ---------------------------------------------------
# L'image Valhalla ne contient aucune carte : router demande un graphe OSM, et
# un graphe OSM est volumineux et DATE. L'embarquer dans l'image la rendrait
# enorme et perimee. On telecharge donc l'extrait voulu, et Valhalla batit ses
# tuiles a partir de lui au premier demarrage.
#
# CE QUE FAIT CE SCRIPT (ET CE QU'IL NE FAIT PAS)
# -----------------------------------------------
# Il TELECHARGE un extrait .osm.pbf dans ./docker/valhalla/custom_files. Il ne
# construit PAS les tuiles : c'est le conteneur valhalla qui s'en charge au
# `docker compose up`. On separe les deux parce que le build est long et qu'on
# veut pouvoir deposer plusieurs extraits (plusieurs pays) AVANT de batir une
# seule fois.
#
# PANAFRICAIN : UN PAYS A LA FOIS
# -------------------------------
# geo est panafricain, mais router tout un continent est inutilement lourd en
# local. Par defaut on prend le Mali (marche principal, cf
# importer-referentiel-mali.sh). Pour couvrir d'autres pays, relancer ce script
# avec leur URL Geofabrik : Valhalla batit un graphe unique a partir de TOUS les
# .pbf presents dans custom_files.
#
#   ./scripts/provision-valhalla.sh
#   ./scripts/provision-valhalla.sh https://download.geofabrik.de/africa/senegal-latest.osm.pbf
#
# Catalogue des extraits : https://download.geofabrik.de/africa/
set -euo pipefail

# Region OSM a router. Par defaut le Mali.
REGION_URL="${1:-https://download.geofabrik.de/africa/mali-latest.osm.pbf}"

RACINE="$(cd "$(dirname "$0")/.." && pwd)"
DEST_DIR="$RACINE/docker/valhalla/custom_files"
mkdir -p "$DEST_DIR"

FICHIER="$DEST_DIR/$(basename "$REGION_URL")"

echo "[provision-valhalla] Extrait OSM : $REGION_URL"
echo "[provision-valhalla] Destination : $FICHIER"

if [ -f "$FICHIER" ]; then
  echo "[provision-valhalla] Deja present ($(du -h "$FICHIER" | cut -f1)) : on ne retelecharge pas."
  echo "[provision-valhalla] Pour forcer : supprimer le fichier puis relancer."
else
  curl -fL --progress-bar -o "$FICHIER.partiel" "$REGION_URL"
  mv "$FICHIER.partiel" "$FICHIER"
  echo "[provision-valhalla] Telecharge ($(du -h "$FICHIER" | cut -f1))."
fi

cat <<'ETAPES'

Etapes suivantes (build par vos soins) :
  1. Batir et demarrer le moteur (le premier up construit les tuiles, c'est long) :
       docker compose -f docker-compose-minimal.yml up -d valhalla
  2. Suivre la construction :
       docker logs -f valhalla
  3. Attendre que /status reponde :
       curl http://localhost:8002/status
  4. Brancher geo dessus — dans .env :
       ROUTAGE_VALHALLA_URL=http://localhost:8002
  5. Prendre en compte sans redemarrer geo (ValhallaAdapter est @RefreshScope) :
       curl -X POST http://localhost:8084/actuator/refresh
     ou relancer geo-service.

Verifier que le routage est bien ROUTE (et non repli ligne droite) : la reponse
de /internal/geo/itineraire doit porter "source":"VALHALLA", pas "HAVERSINE".
ETAPES
