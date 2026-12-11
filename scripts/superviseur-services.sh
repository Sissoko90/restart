#!/usr/bin/env bash
# =============================================================================
# Superviseur de services Restart (développement)
#
# POURQUOI : en dev, les services lancés en `java -jar` se font tuer (pression
# mémoire de la machine). Quand user-service ou le gateway tombe, l'interface
# admin perd ses actions, la connexion renvoie 502, etc. Ce superviseur relance
# tout service dont le port n'écoute plus — sans jamais en lancer deux (il
# vérifie d'abord qu'aucun processus du même jar ne tourne déjà, ce qui évite un
# BindException pendant les ~15 s d'amorçage).
#
# USAGE : ./scripts/superviseur-services.sh   (tourne en boucle, toutes les 30 s)
# ARRÊT : tuer le processus, ou `pkill -f superviseur-services.sh`.
# =============================================================================
set -u

# Racine du dépôt = parent de ce script, quel que soit le répertoire d'appel.
cd "$(dirname "$0")/.." || exit 1

# Secrets (DB, Redis, SMTP…) : les services relancés en héritent.
set -a
[ -f .env ] && . ./.env
set +a

LOGDIR="${SUPERVISEUR_LOGDIR:-/tmp/restart-logs}"
mkdir -p "$LOGDIR"
INTERVALLE="${SUPERVISEUR_INTERVALLE:-30}"

# service:port — l'ordre vaut pour un démarrage à froid (config d'abord, le
# gateway en dernier). Pour un redémarrage isolé, l'ordre est sans effet.
SERVICES=(
  "config-service:8888"
  "interface-service:8088"
  "auth-service:8082"
  "user-service:8083"
  "notification-service:8086"
  "market-service:8092"
  "order-service:8093"
  "gateway-service:8081"
)

journal() { echo "$(date '+%F %T') [superviseur] $*" >> "$LOGDIR/superviseur.log"; }

journal "Démarrage du superviseur (intervalle ${INTERVALLE}s, logs dans $LOGDIR)"

while true; do
  for entree in "${SERVICES[@]}"; do
    nom="${entree%%:*}"
    port="${entree##*:}"
    jar="$nom/target/$nom-0.0.1-SNAPSHOT.jar"

    # Pas de jar construit → rien à superviser pour ce service.
    [ -f "$jar" ] || continue

    # Vivant si le port écoute OU si un processus java de ce jar existe déjà
    # (couvre la fenêtre d'amorçage : le port n'est pas encore lié mais le
    # processus tourne — ne surtout pas en lancer un second).
    if lsof -ti:"$port" >/dev/null 2>&1 || pgrep -f "$jar" >/dev/null 2>&1; then
      continue
    fi

    journal "$nom (:$port) à l'arrêt — relance"
    nohup /usr/bin/java -jar "$jar" > "$LOGDIR/$nom.log" 2>&1 &
    disown
  done
  sleep "$INTERVALLE"
done
