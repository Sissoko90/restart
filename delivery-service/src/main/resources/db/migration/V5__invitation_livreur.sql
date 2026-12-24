-- ---------------------------------------------------------------------------
-- V5 : invitation de livreur par un partenaire (consentement a l'acceptation).
-- ---------------------------------------------------------------------------
-- Un livreur EST un compte auth (auth_user_id unique). Laisser un partenaire lier
-- un authUserId arbitraire depuis le corps d'une requete permettait d'associer,
-- voire de squatter, le compte d'un tiers sans consentement. On renverse la
-- charge : le partenaire INVITE (par un contact qu'il connait) et le livreur n'est
-- cree qu'a l'ACCEPTATION, par l'invite authentifie, avec son propre sub.
--
-- On ne stocke que l'empreinte SHA-256 du jeton (token_hash, 64 hex), jamais le
-- jeton en clair, remis une seule fois au partenaire. L'acceptation est a usage
-- unique : un UPDATE garde sur statut = 'EN_ATTENTE' et expire_le tranche deux
-- acceptations concurrentes.
CREATE TABLE invitation_livreur (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partenaire_id   UUID NOT NULL REFERENCES partenaire (id),
    nom             VARCHAR(200),
    telephone       VARCHAR(40),
    email           VARCHAR(200),
    zone_base_id    UUID,
    capacite_max    INTEGER,
    vehicule_id     UUID,
    token_hash      VARCHAR(64) NOT NULL UNIQUE,
    statut          VARCHAR(20) NOT NULL DEFAULT 'EN_ATTENTE',
    expire_le       TIMESTAMP NOT NULL,
    accepte_par     VARCHAR(100),
    accepte_le      TIMESTAMP,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX invitation_livreur_partenaire ON invitation_livreur (partenaire_id, created_at DESC);
