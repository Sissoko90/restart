#!/usr/bin/env bash
# =============================================================================
# Construit les images Docker des services Restart depuis le Dockerfile unique.
#
#   ./deploy/build-images.sh                 # construit TOUS les services
#   ./deploy/build-images.sh market-service  # un seul (ou plusieurs)
#   ./deploy/build-images.sh market-service order-service
#
# Variables :
#   REGISTRY   préfixe des images   (défaut : ghcr.io/sissoko90/restart)
#   TAG        étiquette            (défaut : dev)
#
# GHCR exige des noms en minuscules — d'où sissoko90 (et non Sissoko90).
# Le build part de la RACINE du dépôt : le Dockerfile a besoin de tout le
# réacteur pour compiler platform-commons via `-am`.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

REGISTRY="${REGISTRY:-ghcr.io/sissoko90/restart}"
TAG="${TAG:-dev}"

# Table des services : lue depuis deploy/services.txt, SOURCE UNIQUE partagee
# avec le workflow de deploiement. Format « nom http mgmt », # = commentaire.
# Ajouter un service = une ligne dans services.txt, et nulle part ailleurs.
SERVICES_FILE="${SERVICES_FILE:-$ROOT/deploy/services.txt}"
SERVICES=()
while read -r nom http mgmt; do
  [ -z "${nom:-}" ] && continue           # ligne vide
  case "$nom" in \#*) continue;; esac      # commentaire
  SERVICES+=("${nom}:${http}:${mgmt}")
done < "$SERVICES_FILE"

ports_de() {
  local cible="$1"
  for entree in "${SERVICES[@]}"; do
    IFS=':' read -r nom http mgmt <<<"$entree"
    if [ "$nom" = "$cible" ]; then echo "$http $mgmt"; return 0; fi
  done
  return 1
}

construire() {
  local service="$1" http mgmt
  if ! read -r http mgmt <<<"$(ports_de "$service")"; then
    echo "❌ service inconnu : $service" >&2
    echo "   connus : $(printf '%s ' "${SERVICES[@]%%:*}")" >&2
    return 1
  fi
  local image="${REGISTRY}/${service}:${TAG}"
  echo "🔨 ${service}  (HTTP ${http}, management ${mgmt})  →  ${image}"
  DOCKER_BUILDKIT=1 docker build \
    --build-arg SERVICE="$service" \
    --build-arg HTTP_PORT="$http" \
    --build-arg MGMT_PORT="$mgmt" \
    -t "$image" \
    .
}

if [ "$#" -gt 0 ]; then
  CIBLES=("$@")
else
  CIBLES=()
  for entree in "${SERVICES[@]}"; do CIBLES+=("${entree%%:*}"); done
fi

echo "Registre : ${REGISTRY}    Étiquette : ${TAG}"
echo "Services : ${CIBLES[*]}"
echo "──────────────────────────────────────────────────────────────"
for service in "${CIBLES[@]}"; do
  construire "$service"
done
echo "──────────────────────────────────────────────────────────────"
echo "✅ Terminé. Lister : docker images '${REGISTRY}/*'"
