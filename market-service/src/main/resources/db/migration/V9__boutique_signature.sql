-- Boutique « signature » : de quoi raconter la boutique, pas seulement la lister.
--
-- Identité publique enrichie (histoire, réseaux, vidéo) + une galerie d'affiches
-- (belles photos promotionnelles). Rien du dossier administratif (RCCM/NIF) n'est
-- touché, et le pays ne vient jamais d'ici : ce sont des champs de VITRINE.

ALTER TABLE boutique
    ADD COLUMN histoire   TEXT,
    ADD COLUMN site_web   VARCHAR(500),
    ADD COLUMN facebook   VARCHAR(500),
    ADD COLUMN instagram  VARCHAR(500),
    ADD COLUMN whatsapp   VARCHAR(40),
    ADD COLUMN video_url  VARCHAR(500);

-- La galerie d'affiches d'une boutique : par RÉFÉRENCE à media-service (comme
-- produit_photo). Remplacement complet par le vendeur ; l'ordre de la liste est
-- l'ordre d'affichage. L'URL est signée à la lecture.
CREATE TABLE boutique_image (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    boutique_id  UUID         NOT NULL,
    document_id  VARCHAR(64)  NOT NULL,
    ordre        INTEGER      NOT NULL DEFAULT 0,
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_boutique_image ON boutique_image (boutique_id, ordre);
