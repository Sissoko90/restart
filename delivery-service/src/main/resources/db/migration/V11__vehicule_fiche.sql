-- ---------------------------------------------------------------------------
-- V11 : la FICHE d'un véhicule de la flotte SanKadi.
-- ---------------------------------------------------------------------------
-- Premier départ de la flotte en propre (INTERNAL_FLEET) : avant de dispatcher,
-- on enregistre le moyen de transport (moto, voiture, camion…) avec ce qui
-- l'identifie et le met en règle. La table `vehicule` ne portait que le type,
-- l'immatriculation et la capacité ; on ajoute les informations de la fiche :
--
--   couleur       : distingue deux véhicules de même type sur le terrain ;
--   photo_ref     : une photo du véhicule (URL ou référence média) — à défaut,
--                   l'affichage retombe sur l'illustration du type ;
--   carte_grise   : le certificat d'immatriculation (ce qui y est porté) ;
--   vignette      : la vignette (fiscale / de stationnement) en cours ;
--   stationnement : où le véhicule est garé / rattaché (dépôt, zone).
--
-- Texte libre : on enregistre « ce que la flotte a », sans imposer une structure
-- qui varierait d'un pays à l'autre — même esprit que `type`, chaîne contrôlée
-- par l'applicatif.
ALTER TABLE vehicule ADD COLUMN couleur       VARCHAR(40);
ALTER TABLE vehicule ADD COLUMN photo_ref     VARCHAR(300);
ALTER TABLE vehicule ADD COLUMN carte_grise   VARCHAR(120);
ALTER TABLE vehicule ADD COLUMN vignette      VARCHAR(120);
ALTER TABLE vehicule ADD COLUMN stationnement VARCHAR(200);

-- ---------------------------------------------------------------------------
-- L'ÉTAT d'exploitation : ACTIF | INACTIF | PANNE.
-- ---------------------------------------------------------------------------
-- `actif` (booléen) reste la PORTE DU DISPATCH : seul un véhicule actif est
-- candidat. Mais il ne disait pas POURQUOI un véhicule est hors service — retiré
-- par l'admin, ou immobilisé en panne. On ajoute `etat`, lisible, sans renoncer
-- à `actif` (que le dispatch filtre déjà) :
--   ACTIF   -> actif = TRUE  (dispatchable) ;
--   INACTIF -> actif = FALSE (désactivé par l'admin, cf. suspendu_par_admin) ;
--   PANNE   -> actif = FALSE (immobilisé ; réparer = réactiver).
-- Un véhicule INACTIF ou EN PANNE sort donc du dispatch de la même façon.
ALTER TABLE vehicule ADD COLUMN etat VARCHAR(20) NOT NULL DEFAULT 'ACTIF';

-- Reprise de l'existant : un véhicule déjà désactivé passe à INACTIF, les autres
-- restent ACTIF (défaut). Aucune panne n'existait avant cette notion.
UPDATE vehicule SET etat = 'INACTIF' WHERE actif = FALSE;

-- ---------------------------------------------------------------------------
-- Le NUMÉRO unique de flotte (« chiffre unique » du véhicule).
-- ---------------------------------------------------------------------------
-- Chaque véhicule porte un numéro de flotte propre, distinct de l'immatriculation
-- (qui peut manquer ou changer). Il est UNIQUE : deux véhicules vivants ne
-- partagent jamais le même. Il n'est libéré qu'à la SUPPRESSION du véhicule — un
-- autre peut alors le reprendre (l'index unique l'autorise dès que la ligne part).
-- Colonne nullable pour tolérer l'ancien parc le temps qu'il soit complété ;
-- l'index unique n'empêche pas plusieurs NULL (règle PostgreSQL). Les nouvelles
-- créations l'exigent (validation applicative).
ALTER TABLE vehicule ADD COLUMN numero VARCHAR(40);

-- Reprise : on dote le parc existant d'un numéro dérivé de l'identifiant, donc
-- unique, pour qu'aucun véhicule déjà là ne reste sans numéro.
UPDATE vehicule SET numero = 'V-' || UPPER(SUBSTRING(id::text, 1, 8)) WHERE numero IS NULL;

CREATE UNIQUE INDEX ux_vehicule_numero ON vehicule (numero);
