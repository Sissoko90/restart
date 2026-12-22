# PROMPT DIRECTEUR v2 — geo-service / delivery-service / analytics-service

> **Écrit pour : l'ingénieur ou l'agent qui implémentera ces services plus tard.**
> **Ce document corrige et remplace `prompte.md`** : même esprit (surtout ses garde-fous
> vie-privée et anti-abus, conservés), mais **dégraissé, aligné au dépôt réel et phasé**.
> Il décrit bases, technos, structures, API, machines à états et implémentation non-bloquante.
> Ce n'est **pas** du code ; les quelques extraits sont illustratifs.

---

## 0. Ce qui a changé par rapport à `prompte.md` (à lire d'abord)

1. **Pas « tout, niveau mondial, d'un coup ».** Objectif **réaliste** : petite équipe, marché
   malien, auto-hébergement. Livraison **progressive** par phases P0→P5 (section 8).
2. **Noms réels du dépôt.** On ne crée pas « geolocation-service » : on **réutilise le squelette
   `geo-service`** (port 8084). `delivery-service` est **spécifique SanKadi** (hors socle).
3. **Non-blocage = règle n°1** (section 3), CPU inclus (angle mort).
4. **RGPD câblé, pas seulement affirmé** (section 4) : effacement + export + consentement **avant**
   toute collecte.
5. **Cut-list explicite** (section 7) : beaucoup de l'original est **différé**, hors critères
   d'acceptation initiaux.
6. **Réutiliser l'existant** (payment, notification, media, quotas, security, order-promo) —
   ne rien recréer.
7. **Nouvelle exigence : API d'intégration MARCHANDS** (section **6bis**) — les boutiques peuvent
   gérer catalogue/stock/prix **via API** (brancher leur propre ERP), sœur de la Partner API delivery
   mais pour **market**. Extension de market-service (côté SanKadi), ajoutée au phasage (**P-M**).

---

## 1. Cadrage & principes

### 1.1 Objectif
Construire, **par étapes livrables**, trois capacités : (a) **géospatiale** transversale, (b) un
**MVP logistique** pour la marketplace, (c) une **couche analytique + recommandation** minimale.
Chaque phase doit être **mise en production utile** avant la suivante. On refuse le « big bang ».

### 1.2 Principes du dépôt (à respecter tels quels)
- **Spring Boot 4.0.10, Java 17, WebFlux réactif, Project Reactor.** R2DBC + Flyway.
- **Microservices, database-per-service**, moteur de stockage choisi par domaine.
- **Kafka (reactor-kafka)** comme **unique** bus événementiel. **Interdit** d'introduire un 2ᵉ bus.
- **config-service** (profil `native`, sert `config-repo/dev/*.yml` depuis le disque) + **Consul**
  (découverte ; rappel : l'adresse annoncée est un instantané — un changement réseau impose de
  **purger Consul**, et `instance-id` doit être stable `name:${server.port}`).
- **`platform-commons`** : socle partagé (sécurité, résilience `IDisjoncteurSortant`, événements,
  lecteur d'IP `AdresseIpLitterale`, autorisation interne). Réutiliser, ne pas redéfinir.
- **`/internal/**` non routé** par la passerelle ; appels interservices directs (URL Consul) avec
  en-tête **`X-Internal-Secret`** (valeur en env).
- **Passerelle = UNE seule porte** (`gateway-service`, port 8081, préfixe `/api/v1`).

### 1.3 Garde-fous conservés de l'original (NON négociables)
- Pas de majoration tarifaire fondée sur des données sensibles, une vulnérabilité supposée ou une
  volonté de payer estimée individuellement. Majorations dynamiques **explicables, plafonnées,
  documentées**, basées sur des conditions **opérationnelles objectives**.
- **Pas de surveillance permanente** des déplacements des clients ; pas de collecte GPS de fond.
- **GPS ≠ preuve certaine** de remise physique.
- **Agrégation H3 + seuils minimaux d'observations** pour tout usage statistique/marketing.
- Recommandations **sponsorisées** clairement distinguées du **ranking organique**.
- **Corrélation ≠ causalité** ; ne jamais présenter une estimation historique comme une mesure
  temps réel.
- **Argent : `BigDecimal` ou entiers monétaires**, jamais `float`/`double`.

---

## 2. Intégration à l'existant (noms et câblage RÉELS)

### 2.1 Où vit chaque service
| Service | Nature | Dépôt cible | Routage passerelle |
|---|---|---|---|
| **geo-service** (port 8084) | **Socle agnostique** (transversal) | `restart-platform` + SanKadi | Java `GatewayRoutesConfig` + `CheminCible` |
| **delivery-service** | **Spécifique SanKadi** (couplé order/market/payment) | SanKadi uniquement | **`gateway.produit.routes` (config)** |
| **analytics-service** | **Socle** (coquille de lecture) | `restart-platform` + SanKadi | Java `GatewayRoutesConfig` + `CheminCible` |

- **geo-service existe déjà en squelette** : `GeoServiceApplication` (13 lignes), `application.yml`
  (port 8084, Consul `register: true`), **hors `<modules>` du réacteur** car son POM est
  servlet+JPA+MySQL. **À faire entrer au réacteur en RÉÉCRIVANT son POM en WebFlux + R2DBC + PostGIS.**
  Ne pas créer un service neuf.
- **delivery-service** : nouveau module **côté SanKadi**. Il est couplé à order/market/payment →
  il se route **par configuration** (`gateway.produit.routes`, comme market/order), **jamais** via
  des `.nest()` en dur dans `GatewayRoutesConfig` (sinon on recrée le couplage que le découplage a
  justement retiré).
- **analytics-service** : socle. **Réconcilier** avec le service « préférences/tracking/reco » déjà
  planifié par le propriétaire : **c'est le même service** (la reco EST l'analytics). Son point
  d'entrée imposé reste **l'export RGPD** (P0).

### 2.2 Ajouter un chemin à la passerelle (procédure exacte)
Pour un chemin **public** de geo/analytics (socle), **3 modifications** : (1) la route dans
`GatewayRoutesConfig`, (2) `JwtWebFilter.isPublicPath`, (3) `SecurityConfig`. Respecter l'**ordre**
(routes spécifiques avant le `/api/v1/admin` général). Pour delivery, **rien en dur** : déclarer le
préfixe dans `gateway.produit.routes` (config-repo).

### 2.3 Réutiliser, NE PAS recréer
- **payment-service existe et est complet** → delivery **ne crée aucun système de paiement** : il
  **calcule** les obligations (rémunération partenaire, commission) et les **remet** à
  payment-service (via `/internal`). Un seul domaine financier.
- **moteur promo d'order-service** → `FREE_DELIVERY` / `PROMOTIONAL_PRICING` et toute logique de
  seuil de livraison gratuite se **coordonnent** avec lui (frontière order↔delivery), sans le doubler.
- **notification-service** (SMS plafonné, push FCM, IN_APP) → tous les événements/alertes
  delivery & geo le réutilisent via `/internal`.
- **media-service** (types signables, preuves) → preuves de livraison et documents partenaires y
  sont stockés ; delivery ne garde que **références/métadonnées/validations**.
- **quotas-service + rate-limiting gateway** → quotas de la Partner API.
- **security-service + `AdresseIpLitterale`** → protection API partenaires et géoloc par IP
  (lecteur d'IP **unique, sans DNS**, octets validés). Note : security-service est **exclu** du
  fan-out RGPD (config globale) ; **les 3 nouveaux services, eux, portent des données
  par-utilisateur et DOIVENT y entrer** (section 4).
- **motif `/admin/stats`** (agrégation à la requête, déjà présent par service) → analytics-service
  **fédère/étend** ce motif, il ne le remplace pas en silence.
- **user-service / interface-service** → livreurs/partenaires **référencent** `authUserId` ; les
  identités restent propriété de user-service. interface-service = **autorité JWT** (seul détenteur
  des clés privées) : tous les jetons/scopes passent par lui.

---

## 3. RÈGLE CENTRALE — non-blocage entrée/sortie de bout en bout

> La garantie centrale du projet (non-blocage **vérifié par BlockHound**) ne doit **pas** régresser.
> Chaque nouveau service ajoute son `NoBlockingCallsTest` (geo n'en a aucun aujourd'hui).

### 3.1 Sur le chemin requête
WebFlux + **R2DBC** partout. Aucune opération bloquante dans un thread **Netty EventLoop**.

### 3.2 Isoler le bloquant sur `Schedulers.boundedElastic()`
- **PostGIS** : le support R2DBC des types spatiaux est immature → les opérations spatiales passeront
  probablement par **JDBC**. Tout accès JDBC spatial est **enveloppé** dans
  `Mono.fromCallable(...).subscribeOn(Schedulers.boundedElastic())`, jamais appelé nu.
- **ClickHouse** (analytics) : pas de driver R2DBC mûr → même isolation.
- Lectures de fichiers, parsing lourd : même traitement.

### 3.3 Le CPU est l'angle mort (leçon BCrypt)
BlockHound **ne détecte pas** une boucle CPU qui monopolise l'EventLoop. Donc : **routing local,
heuristiques de tournée, clustering (K-Means/DBSCAN), TF-IDF, scoring/ranking, inférence ML** =
**hors EventLoop** → **worker dédié** (pool borné), voire **runtime Python séparé** pour le ML
(§3.6). **Garde-fou de SOURCE** (interdire ces appels sur le chemin requête par revue/architecture),
pas seulement un test de comportement.

### 3.4 Fournisseurs externes (Valhalla, trafic, carto) via WebClient réactif
Appels I/O sortants = **WebClient** (non bloquant). Chaque appel : **timeout**, **circuit breaker**
(`IDisjoncteurSortant.proteger(...)` de platform-commons), **retries bornés**, **fallback**,
**budget/quota par fournisseur**, **cache compatible licence**. Le fonctionnement nominal doit
survivre à l'indisponibilité d'un fournisseur externe (ex. trafic → repli vitesses théoriques).

### 3.5 Temps réel : SSE / push, PAS WebSocket
La passerelle proxifie via **`WebClient`, qui ne fait pas la montée en protocole WebSocket** —
c'est pourquoi `/api/v1/notifications-flux` est le **seul** préfixe non routé (`PrefixesSansRoutage`).
Donc le tracking temps réel **ne passe pas** en WebSocket par la passerelle. Choix retenus :
- **SSE** (Server-Sent Events) pour pousser la dernière position/ETA au client, en **bufferisant
  correctement** (cf. règle `gateway-relais-binaire` : jamais relayer un flux en `String` ni en
  `exchangeToMono` → **`byte[]`**), OU
- **réutiliser le push FCM / IN_APP** de notification-service pour les changements d'état.
- Les **tuiles cartographiques** (MapLibre/PMTiles) sont binaires et volumineuses : **CDN / statique
  / cache de tuiles dédié**, **jamais** le chemin requête de la passerelle.

### 3.6 ML / batch : hors du socle WebFlux
analytics-service est **intrinsèquement batch/CPU**. Modèle retenu : **coquille WebFlux** servant des
**résultats pré-calculés** (ClickHouse/Redis/Postgres), le **calcul** se faisant **hors chemin
requête** (consommateurs Kafka, jobs planifiés, worker ; entraînement ML éventuel en **Python**,
inférence via **ONNX Runtime** seulement si un besoin réel est établi).

---

## 4. RGPD / consentement (à CÂBLER, prérequis de toute collecte)

- **Effacement** : les 3 services **rejoignent le fan-out d'effacement** (événement Kafka
  `user.erasure.requested`) + **registre de preuve**, comme order/market/setting. Sans ça, traces
  GPS, profils analytiques et heatmaps **survivraient** à une demande d'effacement.
- **ClickHouse est append-only** → l'effacement par-personne est coûteux. Donc **pseudonymisation
  (identifiant analytique) + agrégation H3 dès la collecte** : on ne stocke pas de trajet individuel
  réidentifiable ; on efface ce qui reste réidentifiable, le reste est déjà agrégé.
- **Consentement par finalité AVANT collecte comportementale/tracking** (distinguer : permission
  technique du navigateur / base légale / finalité opérationnelle / analytique / marketing).
  Réutiliser le motif **« consentement par canal » de setting-service**. Cadre : loi malienne
  2013-015 / APDP.
- **Export RGPD** : ces nouvelles sources de données personnelles sont **sources de l'export**
  (chantier P0, à concevoir dès le départ, pas après coup).
- **Positions individuelles non consultables** par admin/partenaire ; tracking livreur limité aux
  **périodes d'activité autorisées** ; accès client limité à **sa** mission et à la **durée
  nécessaire**.

---

## 5. Spécification par service

### 5.A geo-service (socle, port 8084)

**Rôle.** Infrastructure géospatiale transversale : adresses, zones/geofencing, itinéraires &
matrices, positions actives, agrégats géographiques. **Fournit de la donnée géo, ne prend aucune
décision commerciale** (celles-ci restent aux services métier).

**Base.** **PostgreSQL + PostGIS** dédié (`geo_service_db`). Accès spatial JDBC **isolé**
`boundedElastic`. **Redis** pour les positions actives et recherches de proximité rapides. **H3**
(bibliothèque Java `h3-java` — appels CPU, à garder courts/hors EventLoop si volume) pour index et
agrégations.

**Tables/agrégats clés (MVP).**
- `zone` : `id`, `type` (ADMINISTRATIVE/DELIVERY/PRICING/PARTNER_COVERAGE/RESTRICTED…), `nom`,
  `geom geometry(MultiPolygon,4326)`, `priorite`, `version`, `actif`, `effet_debut/fin`. Index
  **GIST** sur `geom`.
- `point_interet` (repères), optionnel au MVP.
- (positions actives : **Redis GEO**, pas une table ; historique différé.)

**1ʳᵉ migration Flyway (illustratif).**
```sql
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE TABLE zone (
  id UUID PRIMARY KEY, type VARCHAR(30) NOT NULL, nom VARCHAR(120) NOT NULL,
  geom geometry(MultiPolygon,4326) NOT NULL, priorite INT NOT NULL DEFAULT 0,
  version INT NOT NULL DEFAULT 1, actif BOOLEAN NOT NULL DEFAULT TRUE,
  effet_debut TIMESTAMPTZ, effet_fin TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL, updated_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_zone_geom ON zone USING GIST (geom);
```

**Technos — RETENUES (MVP) vs DIFFÉRÉES.**
- Retenues : **PostGIS** (zones, point-in-polygon, distances), **MapLibre GL JS + PMTiles statiques**
  (affichage/sélection sur carte, hébergés en statique/CDN), **H3** (agrégats), **Redis GEO**
  (dernières positions), **Valhalla** derrière un port `RoutingProvider` (WebClient) **avec repli
  haversine/zone**.
- Différées : **Nominatim** (import OSM lourd, **couverture Mali faible** → pas au départ ; privilégier
  sélection manuelle sur carte), **Martin** (serveur de tuiles dynamique), **VROOM/optimisation**,
  isochrones, map-matching avancé, trafic temps réel.

**Modules réduits.** `address`, `zone` (geofencing), `routing` (+ `matrix`), `tracking`
(dernière position), `provider` (ports/adaptateurs), `privacy`, `shared`. (Pas 18 modules.)

**API.** Public via `CheminCible` (`/api/v1/geo/...`) : géocodage inverse léger, recherche de
quartiers, **zone-de-point** (quelle zone contient ce point), **frais/éligibilité** (retourne la
zone, PAS le prix — le prix appartient au métier), matrice distance/temps. Interne `/internal/geo/...`
pour delivery (matrices, point-in-polygon en lot).

**Non-bloquant concret.** `RoutingProvider`/`MatrixProvider`/`GeocodingProvider` = **ports**, adaptateurs
`ValhallaAdapter` (WebClient + disjoncteur + repli haversine). PostGIS via `JdbcTemplate` **enveloppé**
`boundedElastic`. `h3` et calculs géométriques lourds = hors EventLoop si volumineux. **BlockHound +
`NoBlockingCallsTest` à créer.**

---

### 5.B delivery-service (spécifique SanKadi)

**Rôle & décision de cadrage.** **MVP = moteur de livraison DE LA MARKETPLACE** (commande → livraison),
**couplé** à order/market/payment. L'agrégat est conçu pour **accueillir plus tard** des livraisons
hors-commande (à la demande, interentreprises) **sans réécriture**, mais ces usages sont **différés**.
**INTERNAL_FLEET et PARTNER_MANAGED utilisent le MÊME moteur** (pas deux moteurs). `PARTNER_API`
différé en P4.

**Base.** **PostgreSQL R2DBC** (`delivery_service_db`). **Outbox** (publication Kafka fiable) +
**inbox** (idempotence des événements entrants). Argent en `BigDecimal`.

**Agrégats/tables clés (MVP).**
- `delivery` (agrégat racine) : `id`, `reference_unique`, `commande_id?`, `origine`, `type_prestation`,
  `priorite`, **snapshots d'adresse** collecte & destination (pays/ville/commune/quartier/repère/lat/lng
  — figés), `statut`, `partenaire_id?`, `agence_id?`, `livreur_id?`, `vehicule_id?`, `distance_estimee`,
  `duree_estimee`, `tarif_client`, `remuneration_partenaire`, `version_regle_tarifaire`, horodatages.
- `colis` (n par delivery : poids/volume/fragilité/contraintes), `etape`/`stop` (collecte/remise),
  `affectation` (offre→acceptation), `devis`, `preuve` (références media), `incident`,
  `reglement_ligne`. `partenaire`, `livreur` (réf `authUserId`), `vehicule`.
- `delivery_statut_historique` (transitions auditées) + `outbox` + `inbox`.

**Machine à états — RAMENÉE À ~10 états réels** (au lieu de 28) :
`CREEE → DEVIS → CONFIRMEE → PRETE_RETRAIT → AFFECTEE → COLLECTEE → EN_LIVRAISON → LIVREE → CLOTUREE`,
alternatives terminales : `ANNULEE`, `ECHOUEE`, `RETOUR`. Transitions **explicites** (acteur autorisé,
source→cible, conditions, horodatage, événement Kafka, effets). **Interdire les mises à jour arbitraires
de statut** ; intégrité sous concurrence via **verrou optimiste** (`@Version`) + **idempotence** (inbox) ;
une transition idempotente (ex. LIVREE→LIVREE refusée = déjà fait). Machines distinctes pour affectation
et preuve si nécessaire, sinon état embarqué.

**Tarification (MVP).** Moteur **versionné**, stratégies retenues : **ZONE_BASED + DISTANCE_BASED**
(+ `FIXED_PRICE`, `FREE_DELIVERY` coordonné avec order-promo). **Séparer impérativement** : tarif
client / coût prestation / rémunération partenaire / commission plateforme. **Devis** = `id`, validité,
détail, version de règle, devise, snapshot ; **le montant ne change pas** après acceptation sans
modification explicite. Majoration dynamique différée (et, si introduite, **plafonnée/explicable/objective**).
`TIME/WEIGHT/VOLUME/VEHICLE_BASED`, `DYNAMIC_PRICING`, `SUBSCRIPTION`, contrats négociés = **différés**.

**Dispatching (MVP).** `MANUAL` + `AUTOMATIC` simple (contraintes dures d'abord — statut partenaire,
couverture de zone via geo, capacité, compatibilité colis — puis **score pondéré versionné**). Niveau 2
(livreur) : dispo + **temps routier via les matrices geo** (jamais la distance à vol d'oiseau), charge,
véhicule. **Offres temporaires + expiration + prévention des doubles affectations + protection contre
les événements en retard.** `BROADCAST/SEQUENTIAL/PARTNER_DELEGATED`, fallback multi-partenaires,
**VRP/OR-Tools/VROOM = différés**.

**Règlement.** delivery **calcule** `brut + bonus − pénalités validées ± ajustements = net`, écritures
**immuables** (corrigées par compensation), **jamais rémunéré deux fois**, puis **remis à
payment-service** (qui exécute). SLA/pénalités/bonus/qualité : schéma de données **anticipé**, logique
**minimale** au MVP (une livraison ne doit jamais être pénalisée sur une appréciation subjective isolée ;
seuils + révision humaine).

**Preuves.** **OTP / code de remise** d'abord (via notification-service pour l'envoi, media-service pour
les fichiers éventuels). GPS **jamais** preuve certaine à lui seul.

**API.** Interne : order → delivery (`/internal/deliveries` depuis order, `X-Internal-Secret`). Client :
suivi d'une livraison (sa mission, durée limitée). **Routage par `gateway.produit.routes`.**

**Non-bloquant concret.** R2DBC + outbox/inbox réactifs ; appels geo (matrices) et payment en WebClient
+ disjoncteur ; aucun calcul de tournée sur l'EventLoop. **BlockHound + test.**

---

### 5.C analytics-service (socle, coquille de lecture) — EN DERNIER

**Rôle.** « Cerveau » **transversal et indépendant** : stats + **recommandation**. **Jamais une
dépendance synchrone critique** d'un service métier (si analytics tombe, la vente continue).
**C'est le service « préférences/tracking/reco » déjà planifié** → point d'entrée = **export RGPD (P0)**.

**Architecture data.** `services + front → Kafka → validation/traitement → enrichissement autorisé →
agrégation → stockage analytique → algorithmes → API de lecture`. La coquille WebFlux **ne calcule pas
sur le chemin requête** : elle **sert du pré-calculé**.

**Base.** **ClickHouse** (événements + agrégats, append-only) + **PostgreSQL R2DBC** (configuration
analytique, catalogue d'événements, modèles de reco légers) + **Redis** (résultats chauds : popularité,
candidats reco). Accès ClickHouse **isolé boundedElastic**.

**Collecte des événements.** **Catalogue d'événements à schéma validé** (ex. `ProductViewed`,
`ProductAddedToCart`, `CheckoutStarted`, `SearchNoResults`, `RecommendationClicked`…). **Règle d'or :
un événement FRONTEND n'est JAMAIS source certaine** de paiement/commande/livraison — ces faits viennent
des **services métier** (order/payment/delivery via Kafka). **Pas** de collecte de frappes/mots de
passe/données bancaires ; pas de fingerprinting intrusif ; identifiants **pseudonymisés**.

**Recommandation — RETENUE (MVP) vs DIFFÉRÉE.**
- Retenue : **Niveau 1 Popularité** (fenêtres temporelles + décroissance, par catégorie/zone agrégée),
  **Niveau 2 Content-Based** (TF-IDF/cosine, produits similaires — calcul **hors requête**),
  **Niveau 4 règles d'association** (FP-Growth, « souvent achetés ensemble », seuils minimaux),
  **RFM** (segmentation). Pipeline : candidats → contraintes métier (filtrer supprimés/indispo/vendeur
  suspendu/non livrable) → scoring → ranking → **diversification** → résultats + **explication simple**
  (« souvent acheté avec… », « populaire dans cette catégorie »). **Cold start** géré (popularité,
  nouveautés, choix volontaire de catégories). **Disponibilité/prix reconfirmés** par projection fraîche
  ou le service propriétaire (la reco ne remplace pas les validations du Market).
- Différée : **Niveau 3 collaborative filtering** (ALS/BPR — quand le volume le justifie), **Niveaux 5-7**
  (Learning-to-Rank/LambdaMART, embeddings sémantiques/pgvector), **CLV avancée (BG/NBD, Gamma-Gamma)**,
  **churn ML**, **forecasting ML**, **A/B avancé**, **détection d'anomalies ML**, **MLOps**.

**Évaluation reco.** Precision@K / Recall@K / NDCG / coverage / diversity / CTR / conversion — **ne pas
optimiser que les clics** ; éviter la concentration sur quelques vendeurs ; reco **sponsorisée distincte**.

**Modules réduits.** `ingestion`, `eventcatalog`, `aggregation`, `recommendation`, `segmentation`,
`reporting`, `privacy`, `shared`. (Pas 28 modules ; **aucun** de ces modules ne devient un microservice
distinct.)

**API.** Lecture via `CheminCible` (`/api/v1/analytics/...`, `/api/v1/reco/...`) : reco page d'accueil,
fiche produit, similaires, complémentaires, panier, populaires, locaux ; stats admin (fédère
`/admin/stats`). Réponse reco : id, type, version du modèle, explication, id de requête, validité.
Désactivation de la personnalisation supportée.

**Non-bloquant concret.** Consommateurs Kafka (reactor-kafka) + jobs → ClickHouse/Redis **hors requête** ;
la coquille lit du pré-calculé ; ML (si un jour) en **Python**/ONNX séparé. **BlockHound + test.**

---

## 6. OAuth2 client-credentials (prérequis COMMUN des intégrations externes)

Ce chantier sert MAINTENANT **deux** intégrations externes machine-à-machine : les **partenaires
logistiques** (Partner API delivery, §5.B/P4) **et** les **marchands** (API Marchands, §6bis/P-M).
C'est donc un **prérequis commun** : on l'implémente une fois, avec des **scopes par domaine**
(`delivery:*` pour les transporteurs, `market:*` pour les boutiques).

L'OAuth2 actuel est orienté **social login (Apple/Google)** + JWT utilisateur. Le **grant
`client_credentials` machine-à-machine n'existe pas**. Avant toute API externe : **chantier
auth-service** pour émettre des jetons applicatifs à **scopes granulaires**
(delivery : `delivery:offers:read`, `delivery:status:write`, `delivery:location:write`,
`delivery:proof:write`, `delivery:settlement:read`… ; market : `market:products:read`,
`market:products:write`, `market:stock:write`, `market:prices:write`, `market:orders:read`…),
**isolation stricte par organisation** (partenaire ou boutique), `Idempotency-Key`, rate-limiting
(quotas-service), rotation/révocation des secrets. Jetons/scopes via **interface-service** (autorité JWT).
**Webhooks sortants** : signature HMAC, anti-rejeu, retries + dead-letter, **protection SSRF** (pas de
destination réseau interne/non autorisée — réutiliser `AdresseIpLitterale` pour valider l'hôte).

---

## 6bis. API d'intégration MARCHANDS (extension market-service)

**But & périmètre.** Permettre à une boutique de **« vendre sur SanKadi » en branchant son propre
ERP/stock**, sans passer par l'admin web. C'est une **extension de market-service** → **côté SanKadi,
routée par `gateway.produit.routes` (config), HORS socle** (comme market/order ; jamais en `.nest()`
en dur). Un marchand synchronise via API :
- **Produits** : création / mise à jour / désactivation, variantes, **prix gros & détail** (modèle
  market V5 existant), points-clés, affectation de **catégories**, images.
- **Stock** et **prix** (mises à jour fréquentes, idempotentes).
- **Promotions** : **en coordination** avec le moteur promo d'order-service (ne pas le doubler ;
  frontière seuils/livraison gratuite = order).
- En **lecture** : **ses** commandes (order-service) et **ses** stats boutique
  (`/orders/boutique/stats`, motif `/admin/stats`).

**Sécurité & isolation.**
- **OAuth2 client-credentials** (même prérequis que la Partner API delivery → **même chantier
  auth-service**, §6), **scopes `market:*`** granulaires.
- **Isolation stricte par boutique** : un marchand ne voit/gère QUE sa `boutiqueId`, déduite de
  l'organisation du client OAuth — **IDOR-safe** (404 sur hors-périmètre, jamais 403 révélateur,
  comme le reste de la plateforme). Ne jamais accepter une `boutiqueId` du corps/jeton non vérifiée.
- `Idempotency-Key`, **rate-limiting (quotas-service + plafond gateway)**, pagination, validation des
  entrées, **OpenAPI**, **sandbox + credentials de test**, rotation/révocation des secrets.

**La modération et les règles métier ne sont JAMAIS contournées.** L'API est une autre **porte
d'entrée**, pas un court-circuit :
- Un produit créé/modifié par API suit **le même cycle** qu'en admin : statut **`EN_ATTENTE`** →
  **modération admin market** (le PUT admin qui corrige `EN_ATTENTE` reste la même logique).
- Le compte doit être **MERCHANT**, avec ses **pièces obligatoires déposées** (NIF/RCCM) et sa
  **boutique approuvée + CGV consenties** (version + horodatage). L'API ne court-circuite **ni le
  RBAC, ni les pièces, ni la modération, ni le consentement CGV**.

**Webhooks vers le marchand** (pour synchroniser son ERP) : `OrderReceived`, `OrderCancelled`,
`StockLow`, `ProductModerated`, `PayoutPublished`. **Même cahier que les webhooks delivery** :
**HMAC signés, horodatage, anti-rejeu, retries + DLQ, rotation des secrets, protection SSRF
sortante** (valider l'hôte de destination via `AdresseIpLitterale`, pas de cible réseau interne).

**Réutiliser, pas recréer** : **media-service** (upload d'images **signé**), le **modèle
produit/stock market V5 déjà fait** (prix barré, points-clés, stock, PUT admin corrigeant
`EN_ATTENTE`), **order-service** (commandes), **quotas-service + rate-limiting gateway**,
**security-service + `AdresseIpLitterale`**. L'API expose ces capacités existantes, elle ne
réécrit ni le catalogue ni les commandes.

**Non-bloquant** : WebFlux + R2DBC sur le chemin requête ; validations d'entrée ; **aucune
opération bloquante dans Netty** ; uploads d'images délégués à media-service (références signées).

---

## 7. CUT-LIST (différé — HORS critères d'acceptation initiaux)

Iceberg · Flink · MLflow · **Nominatim** · **OR-Tools/VROOM/VRP avancé** · pgvector / reco sémantique
(niveaux 5-7) · Superset · CLV BG-NBD / Gamma-Gamma · churn ML · forecasting ML · A/B avancé · MLOps ·
détection d'anomalies ML · trafic temps réel externe · machine à états à 28 états · tarification
dynamique/subscription/contrats négociés · optimisation de tournées · application native (le tracking
PWA reste **limité** tant qu'il n'y a pas d'app native — ne jamais prétendre un GPS de fond garanti).

---

## 8. PHASAGE (livrables + critères d'acceptation)

> Ordre justifié : geo est un squelette ; le tunnel de commande **capte déjà** adresse+quartier+GPS ;
> le propriétaire veut **l'export RGPD en premier** ; la reco dépend du tracking/consentement.
> **P-M (API Marchands) est transverse à cet ordre** : elle ne dépend que de market + OAuth2, donc
> elle se place **dès P-OAuth livré**, en parallèle de la ligne geo→delivery→analytics.

- **P0 — Export RGPD + consentement par finalité.**
  Livrables : export des données personnelles (setting/auth + branchement des services existants) ;
  **portail de consentement par finalité** (setting-service, motif « par canal » réutilisé).
  Acceptation : un utilisateur peut exporter ses données et gérer ses consentements ; aucun tracking
  comportemental sans consentement.
- **P1 — geo MINIMAL (dans `geo-service`, POM réécrit WebFlux/R2DBC/PostGIS).**
  Livrables : adresses Mali, sélection sur carte (MapLibre + PMTiles statiques), zones/geofencing
  PostGIS (point-in-polygon), zone-de-point + matrice distance/temps, `RoutingProvider` Valhalla
  (WebClient + disjoncteur + **repli haversine**). Acceptation : `GET /api/v1/geo/...` répond, geo
  entre au réacteur, **BlockHound vert**, le tunnel de commande peut déterminer **zone + frais**.
- **P2 — delivery MVP (SanKadi, routé par config).**
  Livrables : agrégats + machine à états réduite, devis ZONE/DISTANCE, 1 `PARTNER_MANAGED` +
  `INTERNAL_FLEET` sur le même moteur, dispatch manuel + auto simple, preuve OTP (media+notif),
  règlement **remis à payment**. Acceptation : une commande `A_PAYER`/`PAYEE` génère une livraison qui
  traverse les états jusqu'à `LIVREE` ; aucune rémunération en double ; **BlockHound vert**.
- **P3 — tracking.**
  Livrables : dernière position Redis + **SSE/push**, ETA, PWA livreur (limites assumées). Acceptation :
  le client voit la dernière position autorisée + ETA de **sa** mission, sans WebSocket à la passerelle.
- **P-OAuth — socle commun des intégrations externes (chantier auth-service).**
  Livrables : **OAuth2 client-credentials** + scopes par domaine (`delivery:*`, `market:*`), isolation
  par organisation, rotation/révocation des secrets. **Prérequis commun de P4 ET de P-M.**
- **P-M — API Marchands (market — INDÉPENDANTE de geo/delivery/analytics).**
  Comme elle ne touche que **market (V5 déjà fait) + OAuth2**, elle peut démarrer **tôt et en parallèle
  dès P-OAuth livré**, sans attendre geo/delivery/analytics. Livrables : endpoints
  produits/stock/prix/catégories (scopes `market:*`, **isolation par `boutiqueId` IDOR-safe**,
  Idempotency-Key, pagination, OpenAPI, sandbox), lecture de **ses** commandes + stats boutique,
  **webhooks marchands** signés (HMAC/anti-rejeu/DLQ/anti-SSRF). Acceptation : un marchand synchronise
  son catalogue par API, les produits passent par la **modération normale** (`EN_ATTENTE`), il ne
  voit/gère QUE sa boutique ; ni RBAC, ni pièces (NIF/RCCM), ni modération, ni CGV contournés.
- **P4 — Partner API delivery + webhooks.**
  Livrables (après P-OAuth) : endpoints missions/offres/statuts/preuves, scopes `delivery:*`, quotas,
  webhooks signés + anti-rejeu + **anti-SSRF**. Acceptation : un partenaire externe consomme/accepte
  des missions dans son périmètre, sans voir les PII des offres non acceptées.
- **P5 — analytics MINIMAL (en dernier).**
  Livrables : events Kafka existants → ClickHouse/Postgres, stats pré-calculées (product/customer/
  merchant/logistics), **reco niveaux 1-2 + association + RFM**. Acceptation : les API reco répondent du
  pré-calculé, aucune reco d'indisponible, personnalisation désactivable, **rien sur le chemin requête
  ne bloque** ; tout le ML avancé reste différé.

---

## 9. Ce qu'il ne faut PAS faire (anti-patterns)

- **WebSocket à travers la passerelle** (elle proxifie en WebClient) → SSE/push.
- **Bloquer Netty** : JDBC/PostGIS, ClickHouse, routing/clustering/ML **sans isolation** → boundedElastic
  / worker / Python ; CPU surveillé par revue, pas seulement BlockHound.
- **Recréer** paiement / notification / media / quotas / security / promo-order.
- **delivery en `.nest()` en dur** dans `GatewayRoutesConfig` → `gateway.produit.routes` (config).
- **Secrets** en base / `config-repo` / front → **env / `secrets/`** uniquement.
- **Surveillance GPS individuelle** des clients ; consultation arbitraire des positions ; GPS comme
  preuve de remise.
- Traiter une **estimation historique** comme une mesure **temps réel**.
- **Lancer les 3 services d'un coup** : suivre P0→P5.
- Créer **« geolocation-service »** : réutiliser **`geo-service`**.
- Relayer un **binaire/flux en `String`** à la passerelle (U+FFFD) → `byte[]`.
