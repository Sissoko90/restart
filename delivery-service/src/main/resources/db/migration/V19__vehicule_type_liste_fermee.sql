-- Le type de véhicule devient une LISTE FERMÉE au niveau de la base.
--
-- Pourquoi : l'invariant « permis obligatoire si type = VOITURE » échoue ouvert
-- sur toute valeur non canonique (casse, espaces, synonyme, donnée héritée). Le
-- service rejette désormais 400 tout type hors liste à l'écriture ; ici on met
-- l'EXISTANT en règle et on pose un garde-fou en base (défense en profondeur).

-- 1. Canoniser les types présents (trim + majuscules), miroir de canoniserType().
UPDATE vehicule SET type = UPPER(TRIM(type));

-- 2. Type inconnu (donnée héritée) : la colonne `type` est NOT NULL, on marque donc
--    les lignes d'un SENTINEL 'INCONNU' (plutôt que deviner une vraie valeur) et on
--    les sort du dispatch. 'INCONNU' n'est pas une valeur applicative (canoniserType
--    la rejette) : validerPermis la traite comme fail-closed (permis exigé), et
--    definirActif refuse de réactiver tant que le type n'est pas corrigé. On pose
--    aussi suspendu_par_admin = TRUE (comme V6), pour que le portail partenaire ne
--    puisse pas réactiver. On ne supprime rien (missions/règlements liés).
UPDATE vehicule
   SET type = 'INCONNU', actif = FALSE, etat = 'INACTIF', suspendu_par_admin = TRUE
 WHERE type NOT IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE');

-- 3. Garde-fou : seules les quatre valeurs canoniques — plus le sentinel 'INCONNU'
--    des lignes neutralisées — sont désormais stockables. Les nouvelles écritures
--    passent de toute façon par la validation applicative (qui, elle, interdit même
--    'INCONNU') ; ce CHECK ferme la porte à un accès direct en base.
ALTER TABLE vehicule
  ADD CONSTRAINT vehicule_type_valide
  CHECK (type IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE', 'INCONNU'));
