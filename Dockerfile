# syntax=docker/dockerfile:1.7
# =============================================================================
# Image générique d'UN service Restart (réacteur Maven multi-modules, Java 21).
#
# POURQUOI UN SEUL Dockerfile paramétré, et non seize :
#   Les seize services sont des applications Spring Boot au MÊME patron (jar
#   exécutable, JRE 21, santé sur le port management). Seize copies auraient
#   dérivé l'une de l'autre. Ici, `--build-arg SERVICE=<module>` produit quand
#   même UNE image indépendante par service — l'objectif « déployer un seul
#   service » est intact.
#
# CONSTRUIRE (depuis la RACINE du dépôt, BuildKit requis) :
#   DOCKER_BUILDKIT=1 docker build \
#     --build-arg SERVICE=market-service \
#     --build-arg HTTP_PORT=8092 \
#     --build-arg MGMT_PORT=18092 \
#     -t ghcr.io/sissoko90/restart/market-service:dev .
#
#   Le script deploy/build-images.sh encode la table service→ports et évite
#   de retaper ces valeurs. config-service est le seul cas particulier :
#   MGMT_PORT = HTTP_PORT = 8888 (pas de port management séparé).
#
# CE QUE L'IMAGE NE CONTIENT PAS (volontairement) :
#   - La configuration : elle vient de config-service au démarrage
#     (CONFIG_SERVER_URL), jamais empaquetée. config-service lui-même monte
#     config-repo en volume — changer un réglage ne reconstruit aucune image.
#   - Les secrets : injectés à l'exécution (Vault, .env en repli).
#   Ces deux points sont traités dans docs/DEPLOIEMENT.md.
# =============================================================================

ARG JDK_IMAGE=maven:3.9-eclipse-temurin-21
ARG JRE_IMAGE=eclipse-temurin:21-jre

# ----------------------------------------------------------------------------
# Étage 1 — compilation du jar du service (et de platform-commons via -am)
# ----------------------------------------------------------------------------
FROM ${JDK_IMAGE} AS build
ARG SERVICE
WORKDIR /src

# Tout le réacteur est copié : `-am` doit pouvoir construire platform-commons,
# dont chaque service dépend à la COMPILATION. Le cache .m2 (BuildKit) évite de
# retélécharger les dépendances à chaque image.
COPY . .

# -Dmaven.test.skip=true : on ne RECOMPILE ni ne rejoue les tests ici — la CI
# est le juge des tests (voir la règle « -DskipTests compile quand même les
# tests »). L'image ne fait que produire l'artefact livrable.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -q -ntp -pl "${SERVICE}" -am -Dmaven.test.skip=true clean package \
 && cp "${SERVICE}"/target/"${SERVICE}"-*.jar /src/app.jar

# ----------------------------------------------------------------------------
# Étage 2 — exécution : JRE 21 nu, utilisateur non-root, santé
# ----------------------------------------------------------------------------
FROM ${JRE_IMAGE} AS runtime
ARG HTTP_PORT
ARG MGMT_PORT

# curl sert UNIQUEMENT au HEALTHCHECK : le JRE n'embarque ni curl ni wget.
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd -r app && useradd -r -g app -d /app app

WORKDIR /app
COPY --from=build /src/app.jar /app/app.jar
RUN chown -R app:app /app
USER app

# MaxRAMPercentage : la JVM respecte la limite mémoire du conteneur.
# ExitOnOutOfMemoryError : un OOM tue le conteneur → l'orchestrateur le relance,
# plutôt qu'un processus zombie qui écoute sans répondre.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

# EXPOSE et HEALTHCHECK n'IMPOSENT pas le port au service (celui-ci vient de
# config-repo) : ils documentent et surveillent. Les valeurs sont figées au
# build depuis les build-args.
EXPOSE ${HTTP_PORT} ${MGMT_PORT}

# Santé sur le port management (/actuator/health). start-period large : un
# service attend config-service puis l'autorité JWT au démarrage.
HEALTHCHECK --interval=15s --timeout=3s --start-period=90s --retries=10 \
  CMD curl -fsS "http://localhost:${MGMT_PORT}/actuator/health" || exit 1

# exec : java devient PID 1 et reçoit SIGTERM (arrêt propre). $JAVA_OPTS reste
# surchargeable à l'exécution.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
