-- ==========================================================
-- Images du HERO par défaut (hors événement)
-- ==========================================================
-- Hors d'un événement saisonnier, le hero d'accueil montrait un jeu d'images
-- figé dans le code. On passe à une table : l'admin dépose plusieurs visuels,
-- les active/ordonne, et le site les fait TOURNER — « changer des images de
-- temps en temps » sans redéploiement. Pendant un événement, l'illustration
-- de l'événement prime ; ces images ne servent qu'au hero par défaut.
--
-- L'image est une RÉFÉRENCE media-service (comme un logo de boutique), signée
-- à la lecture — jamais le binaire ici.
-- ==========================================================

CREATE TABLE IF NOT EXISTS hero_image (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    -- Référence de l'image chez media-service (obligatoire : une image sans
    -- fichier n'a rien à montrer).
    image_document_id  VARCHAR(64)  NOT NULL,
    -- Légende optionnelle (accessibilité / éventuel libellé).
    titre              VARCHAR(120),
    -- Lien optionnel au clic.
    lien               VARCHAR(500),
    actif              BOOLEAN      NOT NULL DEFAULT TRUE,
    ordre              INTEGER      NOT NULL DEFAULT 0,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- La lecture publique ne sort QUE les actives, triées par ordre puis date.
CREATE INDEX IF NOT EXISTS idx_hero_image_actives ON hero_image (actif, ordre, created_at DESC);
