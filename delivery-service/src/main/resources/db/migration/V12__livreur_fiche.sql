-- ---------------------------------------------------------------------------
-- V12 : la FICHE d'un livreur de la flotte SanKadi.
-- ---------------------------------------------------------------------------
-- Suite du premier départ de la flotte : après les véhicules (V11), les
-- personnes. On enregistre un livreur par son identité — nom, prénom, téléphone,
-- e-mail (facultatif), pièce d'identité, photo de profil, permis — et non plus
-- seulement par rattachement d'un compte auth.
--
--   prenom         : le nom ne suffit pas à l'exploitation ;
--   email          : facultatif ;
--   piece_identite : la pièce enregistrée (ce qui y est porté) ;
--   photo_profil   : une photo (URL / référence média) ;
--   permis         : le permis de conduire — EXIGÉ si le véhicule affecté est
--                    une VOITURE (contrôle applicatif), facultatif sinon ;
--   boutique_id    : affinité boutique (les commandes de cette boutique peuvent
--                    lui être dirigées ; sinon dispatch intelligent). La zone
--                    d'affinité existe déjà (zone_base_id) ;
--   banni          : bannissement — plus fort qu'une simple désactivation.
ALTER TABLE livreur ADD COLUMN prenom         VARCHAR(200);
ALTER TABLE livreur ADD COLUMN email          VARCHAR(100);
ALTER TABLE livreur ADD COLUMN piece_identite VARCHAR(120);
ALTER TABLE livreur ADD COLUMN photo_profil   VARCHAR(300);
ALTER TABLE livreur ADD COLUMN permis         VARCHAR(120);
ALTER TABLE livreur ADD COLUMN boutique_id    UUID;
ALTER TABLE livreur ADD COLUMN banni          BOOLEAN NOT NULL DEFAULT FALSE;

-- ---------------------------------------------------------------------------
-- Un livreur de flotte INTERNE n'a pas forcément de compte application.
-- ---------------------------------------------------------------------------
-- `auth_user_id` était NOT NULL : delivery ne pouvait enregistrer qu'un livreur
-- déjà titulaire d'un compte auth (pour ouvrir le portail /livreur). Or la flotte
-- en propre inscrit des chauffeurs que le dispatcheur affecte à la main, avant
-- (ou sans) qu'ils ouvrent l'app. On rend donc le lien FACULTATIF : un livreur
-- peut exister comme ressource d'exploitation, puis être relié à un compte plus
-- tard. L'UNIQUE reste (PostgreSQL tolère plusieurs NULL) : deux comptes ne
-- partagent jamais le même livreur.
ALTER TABLE livreur ALTER COLUMN auth_user_id DROP NOT NULL;
