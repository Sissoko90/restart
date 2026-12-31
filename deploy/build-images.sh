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

# service:port_http:port_management — table unique, source de vérité des ports.
# config-service n'a PAS de port management séparé (santé sur 8888).
SERVICES=(
  "config-service:8888:8888"
  "gateway-service:8081:18081"
  "interface-service:8088:18088"
  "auth-service:8082:18082"
  "user-service:8083:18083"
  "media-service:8087:18087"
  "quotas-service:8089:18089"
  "setting-service:8090:18090"
  "security-service:8091:18091"
  "notification-service:8086:18086"
  "market-service:8092:18092"
  "order-service:8093:18093"
  "payment-service:8094:18094"
  "geo-service:8084:18084"
  "delivery-service:8095:18095"
  "analytics-service:8096:18096"
)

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
