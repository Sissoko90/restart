-- Marque : un referentiel TRANSVERSE aux boutiques, pose par l'administration.
--
-- Une marque n'appartient a aucune boutique : deux vendeurs peuvent referencer
-- la meme. Elle porte sa propre identite de VITRINE (histoire, reseaux, video)
-- et une galerie d'affiches, exactement comme la « signature » d'une boutique
-- (V9), mais sans dossier administratif. Le produit la designe par reference.

-- Le referentiel lui-meme. `slug` est unique (une URL publique le porte),
-- `position` ordonne l'affichage, `actif` masque sans supprimer. Logo et
-- banniere sont des REFERENCES a media-service (type IMAGE_MARQUE, signable
-- sans proprietaire) : jamais le binaire, signe a la lecture.
CREATE TABLE marque (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    nom                  VARCHAR(160) NOT NULL,
    slug                 VARCHAR(160) NOT NULL UNIQUE,
    logo_document_id     VARCHAR(64),
    banniere_document_id VARCHAR(64),
    histoire             TEXT,
    site_web             VARCHAR(500),
    facebook             VARCHAR(500),
    instagram            VARCHAR(500),
    whatsapp             VARCHAR(40),
    video_url            VARCHAR(500),
    actif                BOOLEAN NOT NULL DEFAULT TRUE,
    position             INTEGER NOT NULL DEFAULT 0,
    created_at           TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- La galerie d'affiches d'une marque : par REFERENCE a media-service, calquee
-- sur boutique_image. Remplacement complet par l'administration ; l'ordre de la
-- liste est l'ordre d'affichage. L'URL est signee a la lecture.
CREATE TABLE marque_image (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    marque_id   UUID         NOT NULL,
    document_id VARCHAR(64)  NOT NULL,
    ordre       INTEGER      NOT NULL DEFAULT 0,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_marque_image ON marque_image (marque_id, ordre);

-- Le rattachement produit -> marque. ON DELETE SET NULL : supprimer une marque
-- ne detruit pas les articles qui la referencaient — ils perdent seulement leur
-- marque. L'index couvre le filtre `marque` du catalogue.
ALTER TABLE produit ADD COLUMN marque_id UUID REFERENCES marque(id) ON DELETE SET NULL;
CREATE INDEX idx_produit_marque ON produit (marque_id);
