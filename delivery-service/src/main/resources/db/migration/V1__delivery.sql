-- ============================================================================
-- delivery-service — schema initial
-- ============================================================================
-- Le moteur de livraison de la marketplace : une commande payee produit une
-- LIVRAISON, qui traverse CREEE -> DEVIS -> CONFIRMEE -> PRETE_RETRAIT ->
-- AFFECTEE -> COLLECTEE -> EN_LIVRAISON -> LIVREE -> CLOTUREE (issues ANNULEE /
-- ECHOUEE / RETOUR).
--
-- CE QUE CE SCHEMA NE CONTIENT PAS, ET POURQUOI
--
--   Aucune geometrie. geo-service reste proprietaire des zones et des contours ;
--   delivery n'en garde qu'un POINT (latitude/longitude) et des numeriques
--   (distance, duree). Dupliquer la geometrie, ce serait deux verites.
--
--   Aucun mouvement d'argent reel. Le grand-livre `reglement_ligne` ARRETE ce
--   qui est du, mais le versement passe par payment-service, qui n'a pas encore
--   de rail de decaissement. Les lignes restent donc « a regler ».
--
-- L'ARGENT EST EN UNITES MINEURES, DANS UN BIGINT
--
--   Comme order et market. Jamais de flottant : une place de marche additionne,
--   et 0.1 + 0.2 n'est pas 0.3.
--
-- ADRESSES = INSTANTANES
--
--   Collecte (boutique) et destination sont copiees a la creation. La mission
--   doit continuer de dire d'OU et vers OU elle allait, meme si les profils
--   changent ensuite.
--
-- CHAQUE TABLE PORTE created_at ET updated_at (BaseEntity).
-- ============================================================================

-- ---------------------------------------------------------------------------
-- Ressources : partenaires, livreurs, vehicules
-- ---------------------------------------------------------------------------
CREATE TABLE partenaire (
    id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    nom                         VARCHAR(200) NOT NULL,
    actif                       BOOLEAN NOT NULL DEFAULT TRUE,
    contact_email               VARCHAR(320),
    contact_telephone           VARCHAR(40),
    zones_couvertes             TEXT,
    part_remuneration_pourcent  NUMERIC(5,2),
    forfait                     BIGINT,
    created_at                  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE livreur (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    auth_user_id        VARCHAR(100) NOT NULL UNIQUE,
    nom                 VARCHAR(200),
    telephone           VARCHAR(40),
    actif               BOOLEAN NOT NULL DEFAULT TRUE,
    type_prestation     VARCHAR(40) NOT NULL DEFAULT 'INTERNAL_FLEET',
    partenaire_id       UUID REFERENCES partenaire (id),
    zone_base_id        UUID,
    capacite_max        INTEGER,
    charge_courante     INTEGER NOT NULL DEFAULT 0,
    vehicule_id         UUID,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX livreur_actif ON livreur (actif, type_prestation);

CREATE TABLE vehicule (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    livreur_id              UUID REFERENCES livreur (id),
    partenaire_id           UUID REFERENCES partenaire (id),
    type                    VARCHAR(40) NOT NULL,
    immatriculation         VARCHAR(40),
    capacite_poids_grammes  INTEGER,
    actif                   BOOLEAN NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ---------------------------------------------------------------------------
-- Livraison : la mission (racine)
-- ---------------------------------------------------------------------------
CREATE TABLE delivery (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference_unique        VARCHAR(40) NOT NULL UNIQUE,
    -- UNIQUE : une commande payee produit au plus UNE livraison (idempotence
    -- du declencheur order.paid). Nullable pour les origines futures sans commande.
    commande_id             UUID UNIQUE,
    origine                 VARCHAR(30) NOT NULL DEFAULT 'MARKETPLACE',
    type_prestation         VARCHAR(40) NOT NULL DEFAULT 'INTERNAL_FLEET',
    priorite                INTEGER NOT NULL DEFAULT 0,
    auth_user_id            VARCHAR(100) NOT NULL,
    boutique_id             UUID NOT NULL,
    statut                  VARCHAR(30) NOT NULL DEFAULT 'CREEE',
    partenaire_id           UUID REFERENCES partenaire (id),
    livreur_id              UUID REFERENCES livreur (id),
    vehicule_id             UUID REFERENCES vehicule (id),

    collecte_pays           VARCHAR(80),
    collecte_ville          VARCHAR(120),
    collecte_adresse        VARCHAR(400),
    collecte_latitude       DOUBLE PRECISION,
    collecte_longitude      DOUBLE PRECISION,

    dest_destinataire       VARCHAR(200),
    dest_telephone          VARCHAR(40),
    dest_pays               VARCHAR(80),
    dest_ville              VARCHAR(120),
    dest_adresse            VARCHAR(400),
    dest_commune            VARCHAR(120),
    dest_quartier           VARCHAR(120),
    dest_repere             VARCHAR(400),
    dest_latitude           DOUBLE PRECISION,
    dest_longitude          DOUBLE PRECISION,

    zone_id                 UUID,
    distance_estimee_m      BIGINT,
    duree_estimee_s         BIGINT,
    tarif_client            BIGINT,
    remuneration_partenaire BIGINT,
    version_regle_tarifaire VARCHAR(40),
    devise                  VARCHAR(10),

    confirmee_le            TIMESTAMP,
    prete_le                TIMESTAMP,
    affectee_le             TIMESTAMP,
    collectee_le            TIMESTAMP,
    en_livraison_le         TIMESTAMP,
    livree_le               TIMESTAMP,
    cloturee_le             TIMESTAMP,
    annulee_le              TIMESTAMP,
    echouee_le              TIMESTAMP,
    retour_le               TIMESTAMP,
    motif                   VARCHAR(500),

    created_at              TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX delivery_par_statut ON delivery (statut, created_at);
CREATE INDEX delivery_par_acheteur ON delivery (auth_user_id, created_at DESC);
CREATE INDEX delivery_par_boutique ON delivery (boutique_id, created_at DESC);
CREATE INDEX delivery_par_livreur ON delivery (livreur_id, statut);

-- ---------------------------------------------------------------------------
-- Colis d'une mission
-- ---------------------------------------------------------------------------
CREATE TABLE colis (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id         UUID NOT NULL REFERENCES delivery (id) ON DELETE CASCADE,
    description         VARCHAR(400),
    poids_grammes       INTEGER,
    longueur_cm         INTEGER,
    largeur_cm          INTEGER,
    hauteur_cm          INTEGER,
    valeur_declaree     BIGINT,
    fragile             BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX colis_par_delivery ON colis (delivery_id);

-- ---------------------------------------------------------------------------
-- Affectation : offre temporaire a un livreur / partenaire
-- ---------------------------------------------------------------------------
CREATE TABLE affectation (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id         UUID NOT NULL REFERENCES delivery (id) ON DELETE CASCADE,
    type_prestation     VARCHAR(40) NOT NULL,
    livreur_id          UUID REFERENCES livreur (id),
    partenaire_id       UUID REFERENCES partenaire (id),
    statut              VARCHAR(30) NOT NULL DEFAULT 'OFFERTE',
    offert_le           TIMESTAMP,
    expire_le           TIMESTAMP,
    repondu_le          TIMESTAMP,
    score               NUMERIC(10,4),
    rang                INTEGER,
    motif               VARCHAR(500),
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX affectation_par_delivery ON affectation (delivery_id, statut);
-- Au plus UNE offre acceptee par mission (anti-double-affectation, filet en base).
CREATE UNIQUE INDEX affectation_une_acceptee_par_delivery
    ON affectation (delivery_id) WHERE statut = 'ACCEPTEE';
-- Balayeur des offres expirees : trouver les OFFERTE echues.
CREATE INDEX affectation_offerte_echue ON affectation (statut, expire_le);

-- ---------------------------------------------------------------------------
-- Preuve de remise (OTP empreinte SHA-256, photo optionnelle)
-- ---------------------------------------------------------------------------
CREATE TABLE preuve (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id         UUID NOT NULL REFERENCES delivery (id) ON DELETE CASCADE,
    type                VARCHAR(20) NOT NULL,
    code_hash           VARCHAR(128),
    media_ref           VARCHAR(500),
    tentatives          INTEGER NOT NULL DEFAULT 0,
    validee             BOOLEAN NOT NULL DEFAULT FALSE,
    validee_le          TIMESTAMP,
    expire_le           TIMESTAMP,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- UNIQUE, et non un simple index : PreuveService fait un « trouver ou creer »
-- (findByDeliveryIdAndType puis save) qui suppose AU PLUS une preuve par
-- (livraison, type). La machine a etats n'ouvre ce chemin qu'une fois (la
-- transition EN_LIVRAISON est atomique), donc la course n'arrive pas en
-- pratique ; l'unicite est le filet qui garantit qu'elle ne pourrait jamais
-- creer un second OTP concurrent dont le compteur de tentatives repartirait a 0.
CREATE UNIQUE INDEX preuve_par_delivery ON preuve (delivery_id, type);

-- ---------------------------------------------------------------------------
-- Registre d'historique des etats (append-only)
-- ---------------------------------------------------------------------------
CREATE TABLE delivery_statut_historique (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id         UUID NOT NULL REFERENCES delivery (id) ON DELETE CASCADE,
    de_statut           VARCHAR(30),
    vers_statut         VARCHAR(30) NOT NULL,
    par_qui             VARCHAR(100) NOT NULL,
    role                VARCHAR(30) NOT NULL,
    motif               VARCHAR(500),
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX historique_par_delivery ON delivery_statut_historique (delivery_id, created_at);

-- ---------------------------------------------------------------------------
-- Grand-livre de reglement (immuable : correction par compensation)
-- ---------------------------------------------------------------------------
CREATE TABLE reglement_ligne (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id         UUID NOT NULL REFERENCES delivery (id),
    beneficiaire_type   VARCHAR(20) NOT NULL,
    livreur_id          UUID REFERENCES livreur (id),
    partenaire_id       UUID REFERENCES partenaire (id),
    montant_brut        BIGINT NOT NULL,
    montant_bonus       BIGINT NOT NULL DEFAULT 0,
    montant_penalites   BIGINT NOT NULL DEFAULT 0,
    montant_net         BIGINT NOT NULL,
    devise              VARCHAR(10) NOT NULL,
    statut              VARCHAR(20) NOT NULL DEFAULT 'A_REGLER',
    reference           VARCHAR(60) NOT NULL UNIQUE,
    note                VARCHAR(500),
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX reglement_par_delivery ON reglement_ligne (delivery_id);
CREATE INDEX reglement_par_statut ON reglement_ligne (statut, created_at);

-- ---------------------------------------------------------------------------
-- Outbox : publication fiable (meme transaction que le changement d'etat)
-- ---------------------------------------------------------------------------
CREATE TABLE outbox (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type      VARCHAR(60) NOT NULL,
    aggregate_id        UUID,
    type_evenement      VARCHAR(80) NOT NULL,
    topic               VARCHAR(120) NOT NULL,
    cle                 VARCHAR(120),
    payload             TEXT NOT NULL,
    envoye              BOOLEAN NOT NULL DEFAULT FALSE,
    envoye_le           TIMESTAMP,
    tentatives          INTEGER NOT NULL DEFAULT 0,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- Relais : balayer les non-envoyes dans l'ordre d'ecriture.
CREATE INDEX outbox_a_envoyer ON outbox (envoye, created_at);

-- ---------------------------------------------------------------------------
-- Inbox : idempotence de consommation (INSERT ... ON CONFLICT DO NOTHING)
-- ---------------------------------------------------------------------------
CREATE TABLE inbox (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cle                 VARCHAR(160) NOT NULL UNIQUE,
    type_evenement      VARCHAR(80) NOT NULL,
    traite_le           TIMESTAMP,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
