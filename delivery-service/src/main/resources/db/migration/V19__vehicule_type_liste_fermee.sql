-- Le type de véhicule devient une LISTE FERMÉE au niveau de la base.
--
-- Pourquoi : l'invariant « permis obligatoire si type = VOITURE » échoue ouvert
-- sur toute valeur non canonique (casse, espaces, synonyme, donnée héritée). Le
-- service rejette désormais 400 tout type hors liste à l'écriture ; ici on met
-- l'EXISTANT en règle et on pose un garde-fou en base (défense en profondeur).

-- 1. Canoniser les types présents (trim + majuscules), miroir de canoniserType().
UPDATE vehicule SET type = UPPER(TRIM(type)) WHERE type IS NOT NULL;

-- 2. Type inconnu (donnée héritée) : on NEUTRALISE (type NULL) et on sort le
--    véhicule du dispatch, plutôt que de deviner une valeur. validerPermis traite
--    un type NULL comme fail-closed (permis exigé) ; l'admin doit re-renseigner un
--    type valide pour réactiver. On ne supprime rien (missions/règlements liés).
UPDATE vehicule
   SET type = NULL, actif = FALSE, etat = 'INACTIF'
 WHERE type IS NOT NULL
   AND type NOT IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE');

-- 3. Garde-fou : seules les quatre valeurs canoniques (ou NULL, neutralisé) sont
--    désormais stockables. Les nouvelles écritures passent de toute façon par la
--    validation applicative ; ce CHECK ferme la porte même pour un accès direct.
ALTER TABLE vehicule
  ADD CONSTRAINT vehicule_type_valide
  CHECK (type IS NULL OR type IN ('VELO', 'MOTO', 'VOITURE', 'CAMIONNETTE'));
