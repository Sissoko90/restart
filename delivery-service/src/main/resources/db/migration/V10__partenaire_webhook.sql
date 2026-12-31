-- ==========================================================
-- Webhooks SORTANTS vers le PARTENAIRE (P4-C).
-- ==========================================================
-- delivery NOTIFIE le systeme du partenaire des evenements qui le concernent
-- (une offre lui est faite, une mission qu'il porte est annulee). C'est le sens
-- INVERSE de l'API entrante /partner/** : ici c'est delivery qui appelle une URL
-- du partenaire.

-- ----------------------------------------------------------
-- Configuration de rappel : UNE par partenaire.
-- ----------------------------------------------------------
-- LE SECRET DE SIGNATURE EST STOCKE RECUPERABLE, ET C'EST VOULU.
-- A la difference de la cle d'API entrante (dont on ne garde que le SHA-256,
-- parce qu'on ne fait que la VERIFIER), ce secret-ci sert a SIGNER chaque appel
-- sortant en HMAC : delivery doit pouvoir le relire a chaque envoi pour calculer
-- la signature que le partenaire verifiera. Il n'y a pas de coffre de cles dans
-- ce depot ; ce secret est de meme nature que gateway.secret.key (un secret
-- partage de signature), pas une empreinte de justificatif. Rotation = reecrire
-- la ligne (le partenaire met a jour sa verification en consequence).
CREATE TABLE partenaire_webhook (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partenaire_id   UUID NOT NULL UNIQUE REFERENCES partenaire (id),
    url             VARCHAR(2048) NOT NULL,
    signing_secret  VARCHAR(128) NOT NULL,
    actif           BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ----------------------------------------------------------
-- Outbox HTTP : un envoi fiable, reessaye avec backoff.
-- ----------------------------------------------------------
-- On ecrit l'evenement a envoyer (dans la meme logique qu'un outbox Kafka), un
-- relais planifie le POSTe signe, puis le marque ENVOYE. Un echec incremente
-- les tentatives et repousse la prochaine (backoff) ; au-dela du plafond, ECHEC.
-- url : capturee a l'enfilement (l'adresse du moment), mais la SIGNATURE utilise
-- le secret COURANT de la config a l'envoi (pour que la rotation prenne effet).
CREATE TABLE partenaire_webhook_envoi (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partenaire_id            UUID NOT NULL REFERENCES partenaire (id),
    url                      VARCHAR(2048) NOT NULL,
    type_evenement           VARCHAR(80) NOT NULL,
    payload                  TEXT NOT NULL,
    statut                   VARCHAR(20) NOT NULL DEFAULT 'A_ENVOYER',
    tentatives               INT NOT NULL DEFAULT 0,
    prochaine_tentative_le   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    derniere_erreur          VARCHAR(500),
    created_at               TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at               TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Chemin du relais : les envois dus (A_ENVOYER et echeance atteinte).
CREATE INDEX partenaire_webhook_envoi_a_traiter
    ON partenaire_webhook_envoi (statut, prochaine_tentative_le);
