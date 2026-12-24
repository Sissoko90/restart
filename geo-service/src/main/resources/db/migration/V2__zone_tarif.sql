-- Tarification des zones « à la Uber » : le frais de livraison peut dépendre
-- du forfait, de la distance au kilomètre, ou de paliers de distance.
--
-- La distance se mesure DEPUIS la boutique (son origine) jusqu'au point de
-- livraison. La zone, elle, reste résolue par géofencing sur le point de
-- livraison (la plus petite zone active qui le contient) ; le MODE de la zone
-- décide ensuite comment le frais se calcule.
--
-- `frais_livraison` (déjà présent) garde son rôle : c'est le forfait en mode
-- FORFAIT, et la part fixe (base) ajoutée au prix kilométrique en mode PAR_KM.
ALTER TABLE zone
    ADD COLUMN mode      VARCHAR(16)   NOT NULL DEFAULT 'FORFAIT',
    ADD COLUMN prix_km   NUMERIC(12,2),
    ADD COLUMN frais_min NUMERIC(12,2),
    ADD COLUMN frais_max NUMERIC(12,2);

-- Paliers de distance (mode PALIERS) : un frais fixe par tranche de distance.
-- `dist_max_km` NULL = tranche ouverte (« au-delà de dist_min_km »). Les bornes
-- sont en kilomètres ; l'ordre d'affichage suit `position`.
CREATE TABLE IF NOT EXISTS zone_palier (
    id          VARCHAR(36)   PRIMARY KEY,
    zone_id     VARCHAR(36)   NOT NULL,
    dist_min_km NUMERIC(8,2)  NOT NULL DEFAULT 0,
    dist_max_km NUMERIC(8,2),
    frais       NUMERIC(12,2) NOT NULL,
    position    INT           NOT NULL DEFAULT 0,
    CONSTRAINT fk_palier_zone FOREIGN KEY (zone_id) REFERENCES zone (id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_palier_zone ON zone_palier (zone_id);
