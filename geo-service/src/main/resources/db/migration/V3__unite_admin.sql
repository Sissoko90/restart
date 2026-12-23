-- ============================================================================
-- Référentiel des UNITÉS ADMINISTRATIVES (régions, cercles, communes...) avec
-- leurs CONTOURS réels. Alimente la définition d'une zone de livraison par
-- SÉLECTION d'unités (au lieu d'un polygone dessiné) : la zone devient l'union
-- des contours choisis, résolue par le MÊME géofencing que les zones dessinées.
--
-- Panafrican / data-driven : rien de codé en dur. On importe par pays (via
-- /geo/admin/referentiel/import, source geoBoundaries CC-BY). `position` suit la
-- hiérarchie déjà déclarée dans `pays_niveau` (Mali : 1=Région, 2=Cercle,
-- 3=Commune). `parent_id` chaîne la cascade et est résolu par CONTENANCE spatiale
-- à l'import (le parent est l'unité de position-1 qui contient le point interne
-- de l'enfant), sans dépendre d'un nommage de propriété fragile.
--
-- Même principe que `zone` : la géométrie ne traverse jamais le fil R2DBC
-- (écrite par ST_GeomFromGeoJSON, relue par ST_AsGeoJSON), donc accès non
-- bloquant sans JDBC.
-- ============================================================================

CREATE TABLE IF NOT EXISTS unite_admin (
    id             VARCHAR(36)                  PRIMARY KEY,
    pays_code      VARCHAR(2)                   NOT NULL,
    position       INTEGER                      NOT NULL,          -- aligné sur pays_niveau.position
    nom            VARCHAR(160)                 NOT NULL,
    nom_normalise  VARCHAR(160)                 NOT NULL,          -- sans accents/casse, pour l'idempotence
    parent_id      VARCHAR(36),                                     -- unité de position-1 (NULL au niveau le plus large)
    source         VARCHAR(32),                                     -- p.ex. 'geoBoundaries'
    geom           geometry(MultiPolygon, 4326) NOT NULL,
    created_at     TIMESTAMP                    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_unite_pays   FOREIGN KEY (pays_code) REFERENCES pays (code) ON DELETE CASCADE,
    -- Un parent effacé ne doit pas effacer l'enfant : on délie, on ré-importe.
    CONSTRAINT fk_unite_parent FOREIGN KEY (parent_id) REFERENCES unite_admin (id) ON DELETE SET NULL,
    CONSTRAINT uk_unite_pays_pos_nom UNIQUE (pays_code, position, nom_normalise)
);

CREATE INDEX IF NOT EXISTS idx_unite_pays_pos ON unite_admin (pays_code, position, parent_id);
CREATE INDEX IF NOT EXISTS idx_unite_geom ON unite_admin USING GIST (geom);
