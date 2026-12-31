#!/usr/bin/env bash
# =============================================================================
# Bootstrap du référentiel administratif du MALI dans geo-service.
#
# Importe, dans l'ordre parent -> enfant, les trois niveaux geoBoundaries
# (source CC BY 4.0, usage commercial autorisé avec attribution) :
#   ADM1 = Région  (position 1)
#   ADM2 = Cercle  (position 2)
#   ADM3 = Commune (position 3)
# alignés sur pays_niveau. Le service rattache chaque enfant à son parent par
# containment spatial (ST_PointOnSurface), donc l'ORDRE des appels compte :
# ADM1 d'abord.
#
# PRÉREQUIS
#   - geo-service en marche (défaut http://localhost:8084), migrations V3/V4
#     appliquées, et spring.codec.max-in-memory-size relevé (>= 2 Mo) : le
#     FeatureCollection des communes pèse ~1,5 Mo.
#   - Un pays « ML » OUVERT dans geo (sinon l'import est refusé).
#   - Un JETON ADMIN (ADMIN ou SUPER_ADMIN) : l'endpoint est @PreAuthorize.
#
# USAGE
#   TOKEN="<jwt admin>" ./scripts/importer-referentiel-mali.sh
#   GEO_URL=http://localhost:8084 TOKEN="..." ./scripts/importer-referentiel-mali.sh
#
# On vise geo-service EN DIRECT (:8084) : il valide lui-même le jeton. Pour
# passer par la passerelle, mettre GEO_URL=http://localhost:8081/api/v1.
# =============================================================================
set -euo pipefail

GEO_URL="${GEO_URL:-http://localhost:8084}"
PAYS="${PAYS:-ML}"      # code ISO alpha-2, tel qu'ouvert dans geo (pays.code)
ISO3="${ISO3:-MLI}"     # code ISO alpha-3, requis par l'API geoBoundaries
UA="RestartGeoImport/1.0"

if [[ -z "${TOKEN:-}" ]]; then
  echo "ERREUR : variable TOKEN (jeton admin) manquante." >&2
  echo "  TOKEN=\"<jwt admin>\" $0" >&2
  exit 1
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

importer_niveau() {
  local adm="$1" position="$2" libelle="$3"

  echo "==> $adm ($libelle, position $position) : résolution de la source geoBoundaries…"
  local meta url
  meta="$(curl -fsS -A "$UA" --proto '=https' --max-time 30 \
    "https://www.geoboundaries.org/api/current/gbOpen/${ISO3}/${adm}/")"

  # L'URL de téléchargement est RENVOYÉE par l'API : on la valide (https + hôte
  # attendu) avant de la passer à curl, pour écarter un schéma file://, une
  # injection d'option, ou un hôte inattendu (SSRF).
  url="$(printf '%s' "$meta" | python3 -c '
import sys, json
from urllib.parse import urlparse
ALLOW = {"www.geoboundaries.org", "geoboundaries.org",
         "github.com", "raw.githubusercontent.com", "media.githubusercontent.com"}
u = json.load(sys.stdin)["simplifiedGeometryGeoJSON"]
p = urlparse(u)
if p.scheme != "https" or p.hostname not in ALLOW:
    sys.exit("URL geoBoundaries inattendue (refusée) : " + u)
print(u)
')"

  echo "    téléchargement : $url"
  curl -fsS -A "$UA" --proto '=https' --proto-redir '=https' --max-time 180 \
    --url "$url" -o "$TMP/${adm}.geojson"

  # Construit le corps ImportReferentielRequest en enrobant le FeatureCollection.
  python3 - "$TMP/${adm}.geojson" "$PAYS" "$position" > "$TMP/${adm}.body.json" <<'PY'
import json, sys
chemin, pays, position = sys.argv[1], sys.argv[2], int(sys.argv[3])
fc = json.load(open(chemin))
json.dump({
    "paysCode": pays,
    "position": position,
    "champNom": "shapeName",
    "source": "geoBoundaries",
    "featureCollection": fc,
}, sys.stdout)
PY

  echo "    POST ${GEO_URL}/geo/admin/referentiel/import"
  local reponse
  # Le jeton passe par --config (substitution de processus), JAMAIS en argv :
  # printf est un builtin bash, donc le secret n'apparaît dans la ligne de
  # commande d'aucun processus (ps, /proc).
  reponse="$(curl -fsS -X POST \
    --config <(printf 'header = "Authorization: Bearer %s"\n' "$TOKEN") \
    -H "Content-Type: application/json" \
    --data-binary @"$TMP/${adm}.body.json" \
    --max-time 180 \
    "${GEO_URL}/geo/admin/referentiel/import")"
  echo "    OK : $reponse"
}

importer_niveau ADM1 1 "Région"
importer_niveau ADM2 2 "Cercle"
importer_niveau ADM3 3 "Commune"

echo "==> Terminé. Vérifier :"
echo "    curl -H 'Authorization: Bearer \$TOKEN' '${GEO_URL}/geo/unites?paysCode=${PAYS}&position=1'"
