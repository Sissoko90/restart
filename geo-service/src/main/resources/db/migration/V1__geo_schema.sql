-- ============================================================================
-- Socle geo PANAFRICAIN, data-driven : AUCUN pays codé en dur.
--
-- Ouvrir un pays = insérer une ligne `pays` + ses `pays_niveau`. Dès lors, les
-- adresses et les zones de ce pays sont acceptées AUTOMATIQUEMENT, sans aucun
-- changement de code. Le Mali n'est qu'une donnée semée, pas une exception.
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS postgis;

-- Pays ouverts (code ISO-3166-1 alpha-2 comme clé naturelle).
CREATE TABLE IF NOT EXISTS pays (
    code           VARCHAR(2)   PRIMARY KEY,   -- ML, SN, CI, NG...
    nom            VARCHAR(80)  NOT NULL,
    actif          BOOLEAN      NOT NULL DEFAULT TRUE,
    indicatif_tel  VARCHAR(8),                 -- +223, +221...
    devise         VARCHAR(8),                 -- XOF, NGN...
    created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP
);

-- Hiérarchie administrative ORDONNÉE et PROPRE à chaque pays
-- (Mali : Région/Cercle/Commune/Quartier ; Sénégal : Région/Département/Commune ;
-- Nigeria : State/LGA ; etc.). C'est cette table qui rend le modèle générique.
CREATE TABLE IF NOT EXISTS pays_niveau (
    id          VARCHAR(36)  PRIMARY KEY,
    pays_code   VARCHAR(2)   NOT NULL,
    position    INTEGER      NOT NULL,         -- 1 = niveau le plus large
    libelle     VARCHAR(60)  NOT NULL,         -- « Région », « Cercle »...
    obligatoire BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP,
    CONSTRAINT fk_pays_niveau_pays FOREIGN KEY (pays_code)
        REFERENCES pays (code) ON DELETE CASCADE,
    CONSTRAINT uk_pays_niveau_position UNIQUE (pays_code, position)
);
CREATE INDEX IF NOT EXISTS idx_pays_niveau_pays ON pays_niveau (pays_code);

-- Adresse d'un utilisateur, GÉNÉRIQUE : les valeurs des niveaux administratifs
-- vivent dans un JSONB (clé = position du niveau, valeur = saisie), ce qui
-- s'adapte à n'importe quelle hiérarchie de pays sans colonne dédiée.
CREATE TABLE IF NOT EXISTS adresse (
    id            VARCHAR(36)  PRIMARY KEY,
    auth_user_id  VARCHAR(36)  NOT NULL,
    pays_code     VARCHAR(2)   NOT NULL,
    niveaux       TEXT         NOT NULL DEFAULT '{}',  -- JSON {"1":"Bamako","2":"..."}
    ligne         VARCHAR(255),                        -- complément libre
    repere        VARCHAR(255),                        -- point de repère
    latitude      DOUBLE PRECISION,                    -- point GPS optionnel
    longitude     DOUBLE PRECISION,
    destinataire  VARCHAR(120),
    telephone     VARCHAR(20),
    par_defaut    BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP,
    CONSTRAINT fk_adresse_pays FOREIGN KEY (pays_code) REFERENCES pays (code)
);
CREATE INDEX IF NOT EXISTS idx_adresse_auth_user ON adresse (auth_user_id);

-- Zones de livraison (frais par zone), par pays. Géométrie PostGIS (WGS84).
-- Créée dès maintenant pour poser le socle PostGIS ; exploitée par le milestone
-- suivant (geofencing ST_Contains → frais selon le point).
CREATE TABLE IF NOT EXISTS zone (
    id              VARCHAR(36)                  PRIMARY KEY,
    pays_code       VARCHAR(2)                   NOT NULL,
    nom             VARCHAR(120)                 NOT NULL,
    geom            geometry(MultiPolygon, 4326) NOT NULL,
    frais_livraison NUMERIC(12,2)                NOT NULL DEFAULT 0,
    devise          VARCHAR(8),
    actif           BOOLEAN                      NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMP                    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP,
    CONSTRAINT fk_zone_pays FOREIGN KEY (pays_code) REFERENCES pays (code) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_zone_pays ON zone (pays_code);
CREATE INDEX IF NOT EXISTS idx_zone_geom ON zone USING GIST (geom);
