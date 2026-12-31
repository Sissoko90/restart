-- ============================================================================
-- Pénalités infligées à un partenaire
--
-- Quand un partenaire ne respecte pas une condition de service imposée par
-- SanKadi (retard, colis perdu/endommagé, refus de mission, indisponibilité,
-- hors zone…), l'admin émet une pénalité avec un motif explicite et un montant.
-- La pénalité est VUE par le partenaire (lecture) et s'impute sur son net à
-- régler — par DÉDUCTION AGRÉGÉE, sans réécrire les lignes de règlement
-- immuables (reglement_ligne). Montant en unités entières (XOF), comme le
-- grand-livre.
--
-- `livraison_id` est optionnel : une pénalité peut viser une mission précise ou
-- rester générale. On NE pose PAS de clé étrangère dure (comme le reste du
-- service), pour ne pas coupler la rétention des pénalités au cycle de vie des
-- missions.
-- ============================================================================

CREATE TABLE penalite (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    partenaire_id UUID         NOT NULL,
    livraison_id  UUID,
    motif         VARCHAR(40)  NOT NULL,
    montant       BIGINT       NOT NULL,
    devise        VARCHAR(8)   NOT NULL DEFAULT 'XOF',
    statut        VARCHAR(16)  NOT NULL DEFAULT 'EMISE',
    note          VARCHAR(2000),
    emise_par     VARCHAR(255),
    created_at    TIMESTAMP,
    updated_at    TIMESTAMP
);

-- Lecture par partenaire (liste + somme des pénalités émises) : chemin chaud.
CREATE INDEX idx_penalite_partenaire ON penalite (partenaire_id);
