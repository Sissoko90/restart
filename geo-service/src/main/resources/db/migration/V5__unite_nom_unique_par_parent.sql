-- ============================================================================
-- V5 : le nom d'une unité administrative n'est unique QUE sous un même parent.
--
-- La contrainte V3 UNIQUE(pays_code, position, nom_normalise) supposait qu'un
-- nom est unique dans tout le pays à un niveau donné. C'est FAUX pour les
-- communes : au Mali, « Diédougou » existe dans quatre cercles différents, et
-- 13 noms de communes sont partagés. L'import des communes (ADM3) était donc
-- rejeté sur la première collision.
--
-- On passe à une unicité PAR PARENT. Au moment de l'import en masse, parent_id
-- est NULL (il est rattaché ensuite par containment spatial) ; comme deux NULL
-- sont distincts dans une contrainte UNIQUE Postgres, aucune collision ne se
-- produit à l'insertion. L'idempotence d'un ré-import reste assurée par la
-- suppression préalable du niveau (supprimerNiveau), pas par cette contrainte.
-- ============================================================================
ALTER TABLE unite_admin DROP CONSTRAINT IF EXISTS uk_unite_pays_pos_nom;
ALTER TABLE unite_admin DROP CONSTRAINT IF EXISTS uk_unite_pays_pos_parent_nom;

ALTER TABLE unite_admin ADD CONSTRAINT uk_unite_pays_pos_parent_nom
    UNIQUE (pays_code, position, parent_id, nom_normalise);
