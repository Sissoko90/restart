-- ============================================================================
-- V2 : deux canaux de vente (particulier / pro) + prix de gros par variante.
--
-- POURQUOI. L'ancien modele exprimait le detail/gros par UN enum `visibilite`
-- EXCLUSIF (PUBLIQUE | RESERVEE_AUX_PRO). Il ne savait donc pas dire « vendu
-- aux particuliers ET aux pros », ni porter un PRIX DE GROS distinct, ni une
-- QUANTITE MINIMALE de gros. On passe a deux drapeaux independants sur le
-- produit, et a un prix de gros + un mini par VARIANTE (la ou vit deja le prix
-- de detail et le stock).
--
-- `visibilite` est CONSERVE le temps de la bascule du code (lu nulle part une
-- fois V2 appliquee et le code migre), puis retire en V3. Les defauts rendent
-- la migration sure sur des donnees existantes.
-- ============================================================================

-- ---- produit : les deux canaux -------------------------------------------
ALTER TABLE produit
    ADD COLUMN accessible_particulier BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN accessible_pro         BOOLEAN NOT NULL DEFAULT FALSE;

-- Reprise depuis l'ancien enum :
--   PUBLIQUE         -> vendu aux particuliers ET visible des pros
--   RESERVEE_AUX_PRO -> pros seulement
-- Dans les deux cas le produit etait visible d'un pro, d'ou accessible_pro=TRUE.
UPDATE produit SET
    accessible_particulier = (visibilite = 'PUBLIQUE'),
    accessible_pro         = TRUE;

-- ---- produit_variante : prix de gros + quantite minimale ------------------
-- `prix_gros` NULLABLE : une variante sans offre de gros ne porte pas de prix
-- de gros. `quantite_mini_gros` par defaut 1 (aucune contrainte de volume).
ALTER TABLE produit_variante
    ADD COLUMN prix_gros          BIGINT,
    ADD COLUMN quantite_mini_gros INTEGER NOT NULL DEFAULT 1;

ALTER TABLE produit_variante
    ADD CONSTRAINT produit_variante_prix_gros_positif
        CHECK (prix_gros IS NULL OR prix_gros >= 0),
    ADD CONSTRAINT produit_variante_mini_gros_positif
        CHECK (quantite_mini_gros >= 1);

-- ---- Index du catalogue pour la nouvelle portee ---------------------------
-- La requete du catalogue filtre desormais sur (pays, accessible_particulier,
-- accessible_pro). On ajoute l'index correspondant ; l'ancien index
-- `idx_produit_catalogue` (sur `visibilite`) sera retire avec la colonne en V3.
CREATE INDEX idx_produit_canaux
    ON produit (pays, accessible_particulier, accessible_pro, categorie_id, created_at DESC)
    WHERE statut_moderation = 'APPROUVE' AND actif = TRUE;
