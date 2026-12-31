# Déploiement de Restart

> Document d'exploitation. Public visé : les opérateurs qui déploient la
> plateforme. Pour l'architecture applicative, voir les autres docs de `docs/`.

Ce document décrit comment la plateforme se déploie **en conteneurs, un service
à la fois**, sur un ou plusieurs serveurs. Il est écrit au fil des étapes de
mise en place :

- **Étape 1** : images Docker par service, construction locale,
  principes multi-serveurs et observabilité. ✅
- **Étape 2 (ce commit)** : secrets via **Vault** (prioritaire), `.env` en
  repli — voir §9. ✅
- **Étape 3 (ce commit)** : déploiement continu (CD) filtré par service,
  `deploy/targets.yml`, config-service lisant un `config-repo` Git en ligne
  (profil `composite-git`) — voir §10. ✅

---

## 1. Principes

**Conteneurs par service.** Chaque service est une image Docker indépendante
(`ghcr.io/sissoko90/restart/<service>`), construite et déployée seule. Déployer
`market-service` ne touche à aucun autre.

**Découverte par Consul, pas d'adresses en dur.** Un service trouve les autres
*par leur nom* via Consul. C'est ce qui permet de répartir les services sur
plusieurs serveurs sans changer une ligne de code (voir §6).

**Configuration centrale, hors des images.** Toute la configuration vient de
`config-service` (Spring Cloud Config Server) au démarrage. Les secrets sont
injectés à l'exécution. **Aucune image ne contient de config ni de secret.**

**La vente ne dépend pas de l'observabilité.** La pile Prometheus/Loki/Tempo/
Grafana est déployée à part : si elle tombe, les services continuent.

---

## 2. Les services et leurs ports

Port management = `1` + port HTTP, **sauf config-service** (santé sur 8888).
Source de vérité des ports : `deploy/build-images.sh`.

| Service | HTTP | Management | Rôle / dépendances |
|---|---|---|---|
| config-service | 8888 | 8888 | Sert la config à tous. **À démarrer en 1er.** |
| interface-service | 8088 | 18088 | **Autorité JWT** (JWKS). Sans lui : tous les jetons en 401. |
| gateway-service | 8081 | 18081 | Point d'entrée public unique. **À démarrer en dernier.** |
| auth-service | 8082 | 18082 | Comptes, connexion, 2FA, OAuth2. PostgreSQL + Kafka. |
| user-service | 8083 | 18083 | Profils, révocation de jetons. PostgreSQL + Redis. |
| media-service | 8087 | 18087 | Documents/images. MongoDB + MinIO. |
| quotas-service | 8089 | 18089 | Quotas. Cassandra. |
| setting-service | 8090 | 18090 | Réglages, préférences, bannières. PostgreSQL. |
| security-service | 8091 | 18091 | Plan de contrôle (bannissements, politique). Redis. |
| notification-service | 8086 | 18086 | Courriel/SMS/push/in-app. Kafka. |
| market-service | 8092 | 18092 | Boutiques, produits, stocks. PostgreSQL. |
| order-service | 8093 | 18093 | Commandes, panier, promos. PostgreSQL + Kafka. |
| payment-service | 8094 | 18094 | Paiement (Orange...). PostgreSQL. |
| geo-service | 8084 | 18084 | Zones, carnet d'adresses. PostgreSQL (port dédié) + PostGIS. |
| delivery-service | 8095 | 18095 | Livraisons, flotte. PostgreSQL + Kafka. |
| analytics-service | 8096 | 18096 | Événements, reco. PostgreSQL + Redis + Kafka. |

`platform-commons` n'est **pas** un service : c'est la bibliothèque partagée,
compilée dans chaque image (voir §4, l'exception du couplage de compilation).

---

## 3. Prérequis d'un hôte

- **Docker** (avec BuildKit) + Docker Compose.
- **Un agent Consul** rejoignant le cluster (pour que les services s'y
  enregistrent et se trouvent). En mono-serveur, Consul tourne déjà dans
  l'infra (`docker-compose.yml`).
- L'**infrastructure de données** jointe par les services : PostgreSQL, MongoDB,
  Cassandra, Redis/Valkey, Kafka, MinIO (voir `docker-compose.yml`).
- Accès réseau aux adresses de `config-service`, `interface-service`, et aux
  datastores de chaque service (voir §6 pour le multi-serveurs).

---

## 4. Construire les images

Depuis la **racine du dépôt** (le build a besoin de tout le réacteur pour
compiler `platform-commons`) :

```bash
# Tous les services
./deploy/build-images.sh

# Un seul (ou plusieurs)
./deploy/build-images.sh market-service
./deploy/build-images.sh market-service order-service

# Registre / étiquette personnalisés
REGISTRY=ghcr.io/sissoko90/restart TAG=dev ./deploy/build-images.sh market-service
```

Le Dockerfile unique (`Dockerfile`, à la racine) est paramétré par
`--build-arg SERVICE=…` ; il produit une image **indépendante** par service
(JRE 21, utilisateur non-root, `HEALTHCHECK` sur le port management).

> **Exception au « un seul service » — le couplage de COMPILATION.**
> Tous les services dépendent de `platform-commons` à la compilation. Une
> modification de `platform-commons` impose donc de **reconstruire tous les
> services**. Le pipeline CD (étape 3) traitera ce cas explicitement.

---

## 5. Lancer un service en conteneur

Une image ne contient ni config ni secret : il faut lui dire **où est
config-service** et lui passer ses variables d'environnement. Exemple minimal
(market-service, sur un hôte où l'infra est joignable) :

```bash
docker run -d --name market-service \
  -e CONFIG_SERVER_URL=http://<hôte-config>:8888 \
  -e SPRING_PROFILES_ACTIVE=dev \
  --env-file ./market.env \
  -p 8092:8092 -p 18092:18092 \
  ghcr.io/sissoko90/restart/market-service:dev
```

- `CONFIG_SERVER_URL` : adresse de config-service (jamais `localhost` hors
  mono-conteneur).
- `--env-file` : les surcharges et le **repli** des secrets (base, Redis…).
  Quand Vault sert un secret, la valeur de `.env` n'est pas utilisée ; elle ne
  sert que si Vault est absent (voir §9). Ce fichier n'est jamais versionné.
- Les ports publiés reflètent la table du §2.

L'orchestration par `docker compose` (un fichier par service) viendra à
l'étape 3 ; `docker run` suffit pour valider une image en local.

### Ordre de démarrage

- **À froid** (toute la plateforme) : `config-service` **d'abord** (sinon les
  autres démarrent sur leurs valeurs par défaut, sans erreur visible),
  `interface-service` **ensuite** (sinon 401 partout), puis les services
  métier, et `gateway-service` **en dernier**.
- **Redéploiement isolé** d'un service déjà en place : **sans ordre** — les
  dépendances (config, JWT, Consul) sont déjà là. C'est tout l'intérêt des
  conteneurs par service.

### Règle des migrations (zéro interruption)

Chaque service exécute **ses** migrations Flyway au démarrage. Pendant un
redéploiement, l'ancien et le nouveau conteneur **coexistent un instant** :
toute migration doit donc être **rétro-compatible** (ajouter une colonne
nullable, jamais la renommer/supprimer dans la même version). Les suppressions
se font en deux temps, sur deux déploiements.

---

## 6. Plusieurs serveurs (un service sur un VPS séparé)

Oui, un service sur un autre VPS communique avec les autres — c'est natif à
Consul. Ce qui doit être vrai :

1. **Réseau privé entre les VPS** (réseau privé du fournisseur ou WireGuard).
   Consul (gossip), Kafka, les bases, Redis **ne doivent jamais** être exposés
   sur l'internet public. C'est le prérequis n°1.
2. **Un cluster Consul** : chaque hôte lance un agent Consul joint aux autres.
   Les services gardent `prefer-ip-address: true` et annoncent leur **IP
   privée** ; en multi-hôtes, ajouter l'hôte à l'`instance-id` pour éviter les
   collisions (`${spring.application.name}:${hostname}:${server.port}`).
3. **Adresses = IP privées réelles, jamais `localhost`** (profil `prod`,
   étape 3) :
   - **Kafka** : `bootstrap-servers` et `advertised.listeners` → l'IP privée de
     l'hôte Kafka (piège classique : laissé sur `localhost`, les autres VPS ne
     joignent pas le broker).
   - **config-service (8888)** et **interface-service (JWT)** : joignables
     depuis **chaque** VPS, sinon config par défaut silencieuse + jetons 401.
   - Chaque service doit joindre **ses** datastores (co-localiser la base avec
     son service, ou l'exposer sur le réseau privé).

Répartir un service ailleurs reviendra à une ligne dans `deploy/targets.yml`
(étape 3) ; le pipeline, lui, ne change pas.

---

## 7. Observabilité (une seule vue, tous serveurs confondus)

La pile `docker-compose-observability.yml` (Prometheus, Alertmanager, Loki,
Tempo, Grafana) tourne **aussi en prod**, sur un hôte dédié de préférence :

- **Prometheus** scrute le `:<management>/actuator/prometheus` de chaque
  service, sur le réseau privé (les cibles deviennent les IP privées des VPS,
  au lieu de `host.docker.internal` en dev). Rappel durcissement : le port
  management **doit** rester derrière le pare-feu (non authentifié par
  conception).
- **Loki** reçoit les logs (un agent — Promtail/Alloy — par VPS les pousse).
- **Tempo** reçoit les traces en OTLP (chaque service pousse vers l'adresse
  centrale ; le `traceId` est déjà propagé de bout en bout).
- **Grafana** agrège les trois → **un panneau unique**, métriques + logs +
  traces, quel que soit le serveur d'origine.

---

## 8. Retour arrière (rollback)

Les images sont étiquetées par SHA de commit. Revenir à la version précédente
d'un service = relancer le conteneur sur l'étiquette précédente :

```bash
docker run -d --name market-service ... ghcr.io/sissoko90/restart/market-service:<sha-précédent>
```

Aucune reconstruction : l'image précédente est déjà dans GHCR. (La procédure CD
de l'étape 3 automatisera ce retour.)

---

## 9. Secrets via Vault (étape 2)

**Secrets** (base, Redis, clés JWT, clé passerelle) : jamais versionnés, jamais
dans une image. **Vault est prioritaire, `.env` est le repli** — de manière
déterministe, sans configuration conditionnelle côté services.

### Comment ça marche

- **Un seul interrupteur** : `CONFIG_BACKEND_PROFILE` sur config-service.
  - `native` (**défaut**) : fichiers locaux uniquement, Vault **jamais**
    contacté — comportement d'avant cette étape, intact.
  - `composite` : backend **composite** = fichiers (`native`) **+** secrets
    (`vault`). Spring Cloud Config Server n'instancie son composite multi-backend
    que sous le profil `composite` ; `config-service/pom.xml` porte
    `spring-vault-core`, sans quoi le type `vault` serait introuvable et le
    démarrage échouerait.
- **Convention de clé** : dans `config-repo`, un secret s'écrit
  `${vault.<clé>:${ENV:}}`. config-service lit `vault.<clé>` dans Vault ; s'il
  est absent (Vault scellé/injoignable), la valeur **retombe sur la variable
  d'environnement** (`.env`). `fail-on-composite-error: false` garantit qu'un
  Vault injoignable **ne bloque pas** le démarrage.
- **Alimenter Vault en dev** : `./deploy/vault-seed.sh` recopie les secrets de
  `.env` vers Vault (KV v2, `secret/application`). Le mapping clé-Vault ↔
  variable est dans le script ; ajouter un secret = une ligne.

### Lancer en mode composite (dev)

```bash
docker compose up -d vault          # Vault dev (en mémoire, descellé)
./deploy/vault-seed.sh              # recopie .env -> Vault
# puis config-service avec :
CONFIG_BACKEND_PROFILE=composite \
VAULT_HOST=127.0.0.1 VAULT_PORT=8200 VAULT_TOKEN=<token> \
  <lancement habituel de config-service>
```

Le défaut reste `native` : ne rien poser = aucun changement de comportement.

### Prod

Vault **scellé** + **AppRole** (pas de token root), politiques par service. Le
`VAULT_TOKEN` du dev est remplacé par un flux de descellement/authentification
distinct. Les valeurs ne sont jamais versionnées. En prod, le backend `native`
du composite sera remplacé par un backend `git` (même `config-repo`, servi en
ligne) — voir étape 3.

### CI

- **`NVD_API_KEY`** : le job CI « OWASP Dependency-Check » exige un secret dépôt
  valide (`Settings > Secrets and variables > Actions`). Clé gratuite :
  <https://nvd.nist.gov/developers/request-an-api-key>.

---

## 10. Déploiement continu — CD par service (étape 3)

Workflow `.github/workflows/deploiement.yml`. **Principe : un push ne
(re)construit et ne livre QUE le service concerné, pas toute la plateforme.**

### Détection — « juste le service concerné »

- Source unique des services : `deploy/services.txt` (nom + ports). Partagée avec
  `deploy/build-images.sh`. Ajouter un service = **une ligne**, nulle part ailleurs.
- `deploy/services-affectes.sh` lit le diff (sur stdin) et déduit les services
  touchés :
  - un fichier sous `<service>/` → ce service ;
  - un changement du **socle partagé** (`platform-commons/`, `pom.xml`,
    `Dockerfile`, `deploy/services.txt`, `config-repo/`) → **tous** (ils en
    dépendent à la compilation, image construite avec `-am`).

### Les trois étapes du workflow

1. **detecter** : calcule la liste des services affectés (matrice).
2. **construire** : build + push de chaque service affecté vers GHCR, étiquettes
   `:main-<sha>` (immuable, pour un rollback précis) et `:main` (dernière sur
   main). Automatique à chaque push sur `main`. Auth = `GITHUB_TOKEN` intégré.
3. **livrer** : SSH vers la cible → `docker pull` + relance. **Manuel** (dispatch
   `livrer=true`) et **gardé par approbation** (environnement GitHub `production`).
   Un push ne livre jamais tout seul.

### Secrets de l'environnement `production` (à créer quand le VPS existera)

| Secret | Rôle |
|--------|------|
| `DEPLOY_SSH_HOST` / `DEPLOY_SSH_USER` / `DEPLOY_SSH_KEY` | accès SSH à la cible |
| `DEPLOY_SSH_KNOWN_HOSTS` | clé d'hôte de la cible (vérification stricte, anti-MITM) |
| `VAULT_ADDR` / `VAULT_TOKEN` | secrets à l'exécution (voir §9) |
| `CONFIG_GIT_URI` / `CONFIG_GIT_USERNAME` / `CONFIG_GIT_PASSWORD` | dépôt de config prod (ci-dessous) |

Durcissement du workflow : valeurs de saisie passées par l'environnement (anti-injection) ; `construire`/`livrer` restreints à `main` ; `packages: write` limité à `construire` ; actions tierces épinglées au SHA ; SSH en vérification d'hôte stricte (`known_hosts`, pas de `accept-new`).

Pas de VPS pour l'instant : la livraison est **inerte** tant que `DEPLOY_SSH_HOST`
est absent (le job le signale et n'échoue pas). `deploy/targets.yml` décrit la
topologie cible (quel service sur quel groupe de serveurs).

### Config de prod servie par git (pas de fichiers locaux)

En prod, config-service tourne sous `CONFIG_BACKEND_PROFILE=composite-git` :
backend **`git`** (clone un dépôt de config versionné, dossier `prod/`) **+**
Vault. Voir `config-repo/prod/README.md` pour le contrat et la mise en place.
`clone-on-start: true` fait échouer vite un démarrage mal configuré.

### Rappel approbation

Dans `Settings > Environments > production` : activer **Required reviewers**.
Toute livraison attendra alors une approbation manuelle avant de toucher la cible.
