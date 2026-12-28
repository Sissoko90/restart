#!/usr/bin/env bash
# ============================================================================
# Demarre toute la plateforme Restart pour une demonstration.
#
# Prerequis : l'infrastructure (PostgreSQL, Consul, Kafka, Redis, MinIO) doit
# tourner. Si elle est dans Docker :
#     docker compose -f docker-compose-minimal.yml up -d
#
# Ce script ne lance QUE les services applicatifs (les 14 jars Spring Boot),
# dans l'ordre : config-service d'abord (les autres lisent leur configuration
# chez lui), puis les services metier (dont geo-service 8084 et delivery-service
# 8095), puis le gateway en dernier (il route vers les services, autant qu'ils
# soient la).
#
# NOTE : un service peut etre mis EN MAINTENANCE depuis l'interface admin
# (SUPER_ADMIN, security-service). Ce n'est PAS un arret de processus : le jar
# tourne, mais la passerelle repond 503 pour ses chemins jusqu'a la levee. Un
# service fraichement demarre qui renvoie 503 au gateway n'est donc pas en panne
# — verifier d'abord les fenetres de maintenance avant de le relancer.
#
# Les journaux vont dans logs/<service>.log. Arret : scripts/arreter-tout.sh
# ============================================================================
set -u
cd "$(dirname "$0")/.." || exit 1
RACINE="$(pwd)"
LOGS="$RACINE/logs"
mkdir -p "$LOGS"

# --- Chargement de .env -----------------------------------------------------
# Seules les lignes KEY=VALUE sont exportees : le .env porte des commentaires
# libres qui ne sont pas des assignations, et un `source` brut s'y casse.
if [ -f .env ]; then
  while IFS= read -r ligne || [ -n "$ligne" ]; do
    case "$ligne" in
      ''|'#'*) continue ;;
      [A-Za-z_]*=*) export "$ligne" ;;
    esac
  done < .env
else
  echo "[!] .env absent : les services risquent de refuser de demarrer."
fi

# MinIO local (docker-compose-minimal.yml) tourne avec les identifiants par
# defaut minioadmin/minioadmin. On les aligne ici : sinon media-service emet
# "InvalidAccessKeyId", sa sante reste DOWN, et le telechargement des pieces
# justificatives comme l'affichage des photos echouent.
export MINIO_ACCESS_KEY=minioadmin
export MINIO_SECRET_KEY=minioadmin

# Compression Netty DESACTIVEE. Activee (defaut), le corps compresse par un
# service passe la passerelle et arrive indecodable au navigateur
# (ERR_CONTENT_DECODING_FAILED sur les reponses non vides de setting/media) :
# les ecrans restent en shimmer. La compression cliente, si besoin, se fait au
# niveau de la passerelle, pas des services derriere elle.
export NETTY_COMPRESSION=false

# --- Java 21 OBLIGATOIRE ----------------------------------------------------
# Les jars sont compiles en Java 21 (version de classe 65.0). Lances avec le
# `java` 17 du PATH, ils echouent par UnsupportedClassVersionError AVANT le
# moindre log applicatif (JarLauncher, pas Spring) : symptome opaque. On fige
# donc Java 21 ici, independamment du PATH de la session, et on echoue vite avec
# un message clair s'il manque.
JAVA21_HOME="${JAVA21_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
if [ -x "$JAVA21_HOME/bin/java" ]; then
  export JAVA_HOME="$JAVA21_HOME"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
if ! java -version 2>&1 | grep -q 'version "21'; then
  echo "[!] Java 21 introuvable (JAVA21_HOME=$JAVA21_HOME)."
  echo "    Les jars sont compiles en 21 ; un java 17 les refuse au lancement."
  echo "    Installer : brew install openjdk@21  — ou exporter JAVA21_HOME."
  exit 1
fi

demarrer() {
  local nom="$1" port="$2"
  local jar="$nom/target/$nom-0.0.1-SNAPSHOT.jar"
  if [ ! -f "$jar" ]; then
    echo "  [!] $nom : jar absent ($jar) — construire d'abord (./mvnw -pl $nom -am package -DskipTests)"
    return
  fi
  if lsof -ti tcp:"$port" >/dev/null 2>&1; then
    echo "  [=] $nom deja en ecoute sur :$port"
    return
  fi
  nohup java -jar "$jar" > "$LOGS/$nom.log" 2>&1 &
  echo "  [+] $nom demarre (PID $!, :$port, journal logs/$nom.log)"
}

attendre_sante() {
  # Port de sante = management (1+port) par defaut ; 4e arg pour surcharger
  # (config-service expose son actuator sur son port principal 8888).
  local nom="$1" port="$2" max="${3:-60}"
  local hport="${4:-1$port}"
  local i code
  for i in $(seq 1 "$max"); do
    code=$(curl -s -o /dev/null -w "%{http_code}" "http://localhost:$hport/actuator/health" 2>/dev/null)
    if [ "$code" = "200" ]; then
      echo "  [ok] $nom sain (:$hport, ${i}x2s)"
      return 0
    fi
    sleep 2
  done
  echo "  [TIMEOUT] $nom (:$hport) pas sain apres $((max*2))s — voir logs/$nom.log"
  return 1
}

echo "=== 1/3  config-service (les autres lisent leur config chez lui) ==="
demarrer config-service 8888
attendre_sante config-service 8888 60 8888

echo "=== 2/3  services metier ==="
demarrer interface-service 8088
demarrer auth-service 8082
demarrer user-service 8083
demarrer media-service 8087
demarrer notification-service 8086
demarrer quotas-service 8089
demarrer setting-service 8090
demarrer security-service 8091
demarrer geo-service 8084
demarrer market-service 8092
demarrer order-service 8093
demarrer payment-service 8094
demarrer delivery-service 8095

echo "=== 3/3  gateway (la seule porte, port 8081) ==="
demarrer gateway-service 8081

echo
echo "Attente de la sante des services cles (jusqu'a 2 min)..."
attendre_sante gateway-service 8081 90
for s in auth-service:8082 interface-service:8088 setting-service:8090 \
         market-service:8092 order-service:8093 user-service:8083 \
         media-service:8087 security-service:8091 payment-service:8094 \
         geo-service:8084 delivery-service:8095; do
  attendre_sante "${s%%:*}" "${s##*:}" 45
done

echo
echo "=== Fait. ==="
echo "Gateway (unique point d'entree) : http://localhost:8081/api/v1"
echo "Frontend : cd '../SanKadi Platform UX_UI Design' && npm run dev   (http://localhost:5173)"
echo "Journaux : $LOGS/<service>.log"
