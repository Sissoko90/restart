-- ============================================================================
-- Une zone peut désormais être définie de DEUX façons, pour un MÊME résultat
-- géométrique (zone.geom reste un MultiPolygon, résolu par le même géofencing) :
--   POLYGONE — dessin à main levée (comportement historique) ;
--   UNITES   — union des contours d'unités administratives sélectionnées
--              (régions/communes), calculée à la création.
-- `zone_unite` mémorise la sélection pour pouvoir la ré-afficher/ré-éditer.
-- La résolution couverture/frais NE CHANGE PAS : elle reste purement géométrique.
-- ============================================================================

ALTER TABLE zone
    ADD COLUMN IF NOT EXISTS type_definition VARCHAR(16) NOT NULL DEFAULT 'POLYGONE';

CREATE TABLE IF NOT EXISTS zone_unite (
    zone_id   VARCHAR(36) NOT NULL,
    unite_id  VARCHAR(36) NOT NULL,
    PRIMARY KEY (zone_id, unite_id),
    CONSTRAINT fk_zu_zone  FOREIGN KEY (zone_id)  REFERENCES zone (id)         ON DELETE CASCADE,
    -- Une unité ré-importée (donc supprimée) retire seulement la ligne de LIEN :
    -- la zone garde son geom (l'union déjà figée), on perd juste la trace de la
    -- sélection d'origine.
    CONSTRAINT fk_zu_unite FOREIGN KEY (unite_id) REFERENCES unite_admin (id)  ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_zone_unite_zone ON zone_unite (zone_id);
