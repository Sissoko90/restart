-- ==========================================================================
-- analytics-service — socle (incrément 1)
-- ==========================================================================
-- APPEND-ONLY : evenements comportementaux (sous consentement) et faits d'achat
-- (depuis order.paid). Identifiants produits par la BASE (gen_random_uuid),
-- comme order/delivery : id nul = ligne neuve cote R2DBC, pas de Persistable.
--
-- Les identifiants de personne ne sont JAMAIS stockes en clair : seul le
-- pseudonyme (HMAC-SHA256 stable) figure, dans sujet_pseudonyme.
--
-- Note horodatages : TIMESTAMP (et LocalDateTime cote entite), convention
-- eprouvee order/delivery pour R2DBC — le pilote mappe TIMESTAMP <-> LocalDateTime
-- sans ambiguite de fuseau.
-- ==========================================================================

-- --------------------------------------------------------------------------
-- evenement_analytique : un evenement comportemental, append-only
-- --------------------------------------------------------------------------
CREATE TABLE evenement_analytique (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    type                VARCHAR(80) NOT NULL,
    sujet_pseudonyme    VARCHAR(128),            -- HMAC authUserId ; NULL si anonyme (differe)
    produit_id          UUID,
    categorie_id        UUID,
    boutique_id         UUID,
    zone                VARCHAR(120),
    session_id          VARCHAR(120),
    occurred_at         TIMESTAMP NOT NULL,
    payload             TEXT,                    -- JSON (texte) : voir EvenementAnalytique
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- L'agregation lit par (type, occurred_at) sur une fenetre glissante.
CREATE INDEX evenement_type_occurred ON evenement_analytique (type, occurred_at);
-- Le produit est la cle des classements de popularite.
CREATE INDEX evenement_produit ON evenement_analytique (produit_id);
-- L'effacement / export RGPD cible par sujet.
CREATE INDEX evenement_sujet ON evenement_analytique (sujet_pseudonyme);

-- --------------------------------------------------------------------------
-- fait_achat : un achat, derive de order.paid (jamais d'un evenement front)
-- --------------------------------------------------------------------------
CREATE TABLE fait_achat (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    commande_id         UUID NOT NULL UNIQUE,    -- pivot d'idempotence (double de l'inbox)
    sujet_pseudonyme    VARCHAR(128),
    boutique_id         UUID,
    pays                VARCHAR(2),
    ville               VARCHAR(160),
    frais_livraison     BIGINT,
    devise              VARCHAR(8),
    occurred_at         TIMESTAMP NOT NULL,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX fait_achat_sujet ON fait_achat (sujet_pseudonyme);
CREATE INDEX fait_achat_boutique ON fait_achat (boutique_id, occurred_at);

-- --------------------------------------------------------------------------
-- inbox_message : idempotence de consommation (order.paid). Calque delivery.
-- --------------------------------------------------------------------------
CREATE TABLE inbox_message (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    cle                 VARCHAR(160) NOT NULL UNIQUE,  -- id de commande pour order.paid
    type_evenement      VARCHAR(80) NOT NULL,
    traite_le           TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
