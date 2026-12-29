-- VALIDATION ADMINISTRATIVE de la flotte enregistrée par un partenaire.
--
-- Un partenaire peut désormais enregistrer un livreur (par invitation) et un
-- véhicule en joignant leurs PIÈCES ; l'admin contrôle puis valide ou rejette.
-- Tant que ce n'est pas VALIDE, la ressource ne roule pas (gardée hors dispatch).

-- 1. État de validation sur livreur et véhicule (+ audit du geste admin).
ALTER TABLE livreur  ADD COLUMN statut_validation VARCHAR(20) NOT NULL DEFAULT 'EN_ATTENTE';
ALTER TABLE livreur  ADD COLUMN motif_rejet       VARCHAR(300);
ALTER TABLE livreur  ADD COLUMN valide_par        VARCHAR(100);
ALTER TABLE livreur  ADD COLUMN valide_le         TIMESTAMP;

ALTER TABLE vehicule ADD COLUMN statut_validation VARCHAR(20) NOT NULL DEFAULT 'EN_ATTENTE';
ALTER TABLE vehicule ADD COLUMN motif_rejet       VARCHAR(300);
ALTER TABLE vehicule ADD COLUMN valide_par        VARCHAR(100);
ALTER TABLE vehicule ADD COLUMN valide_le         TIMESTAMP;

-- 2. L'EXISTANT roulait déjà : on le considère VALIDÉ (ne pas sortir du dispatch
--    des ressources en service). Seules les nouvelles créations PARTENAIRE
--    démarreront EN_ATTENTE (imposé par le service, pas par ce défaut).
UPDATE livreur  SET statut_validation = 'VALIDE';
UPDATE vehicule SET statut_validation = 'VALIDE';

-- 3. Garde-fou base : trois valeurs possibles.
ALTER TABLE livreur
  ADD CONSTRAINT livreur_statut_validation_valide
  CHECK (statut_validation IN ('EN_ATTENTE', 'VALIDE', 'REJETE'));
ALTER TABLE vehicule
  ADD CONSTRAINT vehicule_statut_validation_valide
  CHECK (statut_validation IN ('EN_ATTENTE', 'VALIDE', 'REJETE'));

-- 4. L'invitation PORTE les pièces jointes par le partenaire jusqu'au livreur créé
--    à l'acceptation (documentId media-service). Les numéros de certification
--    (piece_identite, permis) restent établis par l'admin à la validation.
ALTER TABLE invitation_livreur ADD COLUMN piece_identite_ref VARCHAR(80);
ALTER TABLE invitation_livreur ADD COLUMN permis_ref         VARCHAR(80);
ALTER TABLE invitation_livreur ADD COLUMN photo_profil_ref   VARCHAR(300);
