#!/usr/bin/env bash
# ============================================================================
# Arrete TOUS les services applicatifs de la plateforme Restart (les 14 jars,
# geo-service et delivery-service compris) : le motif pgrep ci-dessous attrape
# n'importe quel jar `-0.0.1-SNAPSHOT.jar`, donc tout nouveau service est pris
# en charge sans modification.
#
# N'arrete PAS l'infrastructure Docker (PostgreSQL, Consul, Kafka...) ni le
# serveur de developpement frontend : ceux-la se gerent a part.
#     docker compose -f docker-compose-minimal.yml stop   # pour l'infra
# ============================================================================
set -u

PIDS=$(pgrep -f "target/.*-0.0.1-SNAPSHOT\.jar" 2>/dev/null)
if [ -z "$PIDS" ]; then
  echo "Aucun service Restart en cours."
  exit 0
fi

echo "Arret des services (SIGTERM, arret gracieux Spring Boot)..."
# Un par un : le kill groupe a parfois echoue selon l'environnement d'execution.
for p in $PIDS; do
  nom=$(ps -o command= -p "$p" | grep -oE "[a-z-]+-service" | head -1)
  kill "$p" 2>/dev/null && echo "  TERM ${nom:-$p} ($p)"
done

# Laisser l'arret gracieux se terminer, puis forcer les trainards.
for _ in $(seq 1 10); do
  sleep 2
  RESTE=$(pgrep -f "target/.*-0.0.1-SNAPSHOT\.jar" 2>/dev/null)
  [ -z "$RESTE" ] && break
done
RESTE=$(pgrep -f "target/.*-0.0.1-SNAPSHOT\.jar" 2>/dev/null)
if [ -n "$RESTE" ]; then
  echo "Trainards — SIGKILL :"
  for p in $RESTE; do kill -9 "$p" 2>/dev/null && echo "  KILL $p"; done
fi

echo "Fait. Services arretes."
