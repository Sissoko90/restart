-- ==========================================================
-- Identifiants d'API du PARTENAIRE (integration machine-a-machine).
-- ==========================================================
-- Distinct du portail humain : le portail s'authentifie au JWT (auth_user_id) ;
-- ICI c'est le SYSTEME du partenaire (sa propre flotte) qui appelle, sans
-- personne connectee. Il presente une cle publique + un secret ; delivery
-- l'authentifie derriere /partner/**.
--
-- LE SECRET N'EST PAS STOCKE EN CLAIR
-- -----------------------------------
-- On ne garde que son SHA-256 (comme les refresh/OTP de ce depot), compare a
-- temps constant. Le secret n'est montre QU'UNE FOIS, a l'emission par l'admin ;
-- perdu, on en reemet un (rotation), on ne peut pas le relire. Pas de secret
-- recuperable en base, donc rien a dechiffrer ni a proteger au-dela du hash.
--
-- PLUSIEURS CLES PAR PARTENAIRE
-- -----------------------------
-- On autorise plusieurs lignes par partenaire (rotation sans coupure : emettre
-- la nouvelle, basculer, revoquer l'ancienne). L'unicite porte sur la cle
-- publique, pas sur le partenaire.
CREATE TABLE partenaire_api_credential (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partenaire_id  UUID NOT NULL REFERENCES partenaire (id),
    libelle        VARCHAR(120),
    cle_publique   VARCHAR(64) NOT NULL UNIQUE,
    secret_hash    VARCHAR(64) NOT NULL,
    actif          BOOLEAN NOT NULL DEFAULT TRUE,
    revoque_le     TIMESTAMP,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Chemin d'authentification : retrouver la cle active presentee a chaque appel.
CREATE INDEX partenaire_api_cred_par_partenaire ON partenaire_api_credential (partenaire_id);
