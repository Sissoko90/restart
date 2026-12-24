-- ---------------------------------------------------------------------------
-- V3 : adhesion des partenaires de livraison.
-- ---------------------------------------------------------------------------
-- Un partenaire n'est plus cree par un administrateur : un compte connecte
-- DEPOSE une demande (self-service), qu'un administrateur approuve ou refuse.
-- On etend donc la table existante au cycle d'adhesion plutot que d'en creer
-- une seconde : une demande EST le partenaire, a l'etat EN_ATTENTE.
--
--   auth_user_id : le compte auth du demandeur (sub du jeton). UNIQUE — un
--                  compte ne porte qu'UNE adhesion. C'est aussi la cle du
--                  portail partenaire (findByAuthUserId), comme le livreur.
--   statut       : EN_ATTENTE -> APPROUVE | REFUSE. SUSPENDU n'est pas un
--                  statut : la suspension operationnelle reste portee par
--                  'actif' (un partenaire APPROUVE mais actif=FALSE est hors
--                  dispatch, DispatchService refusant deja un partenaire
--                  inactif). A la creation d'une demande, actif=FALSE : un
--                  partenaire EN_ATTENTE ne recoit donc aucune offre.
--   motif_refus  : redige par l'admin, rendu au demandeur.
--   decide_le /  : trace de la decision (qui, quand).
--   decide_par
--   anonymise_le : parite RGPD avec le livreur (V2). Une fois pose, l'identite
--                  n'est plus ni reecrite ni le compte reactive (UPDATE gardes).
ALTER TABLE partenaire ADD COLUMN auth_user_id VARCHAR(100);
ALTER TABLE partenaire ADD COLUMN statut VARCHAR(30) NOT NULL DEFAULT 'EN_ATTENTE';
ALTER TABLE partenaire ADD COLUMN motif_refus TEXT;
ALTER TABLE partenaire ADD COLUMN decide_le TIMESTAMP;
ALTER TABLE partenaire ADD COLUMN decide_par VARCHAR(100);
ALTER TABLE partenaire ADD COLUMN anonymise_le TIMESTAMP;

-- Un compte ne porte qu'une adhesion. Index unique partiel : les lignes sans
-- compte (eventuels partenaires historiques crees sans demandeur) n'entrent pas
-- dans la contrainte.
CREATE UNIQUE INDEX partenaire_auth_user_id_unique
    ON partenaire (auth_user_id)
    WHERE auth_user_id IS NOT NULL;

CREATE INDEX partenaire_statut ON partenaire (statut);
