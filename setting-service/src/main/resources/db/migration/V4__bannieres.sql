-- ==========================================================
-- Bannières promotionnelles MULTIPLES
-- ==========================================================
-- L'ancienne bannière unique (réglages `banner.*` dans system_setting) ne
-- permettait qu'UN message. On passe à une table : plusieurs bannières, qu'on
-- crée, modifie, supprime, ordonne et programme (période début/fin). Le site
-- les fait tourner une à une en tête ; seules les ACTIVES et dans leur fenêtre
-- s'affichent.
--
-- L'image éventuelle est une RÉFÉRENCE media-service (comme un logo de
-- boutique), signée à la lecture — jamais le binaire ici.
-- ==========================================================

CREATE TABLE IF NOT EXISTS banniere (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    message            VARCHAR(200) NOT NULL,
    lien               VARCHAR(500),
    ton                VARCHAR(20)  NOT NULL DEFAULT 'promo',
    actif              BOOLEAN      NOT NULL DEFAULT TRUE,
    ordre              INTEGER      NOT NULL DEFAULT 0,
    -- Programmation : NULL = pas de borne de ce côté (toujours / sans fin).
    debut              TIMESTAMP,
    fin                TIMESTAMP,
    -- Référence d'une image d'illustration chez media-service (facultative).
    image_document_id  VARCHAR(64),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- Une fenêtre qui se referme avant de s'ouvrir n'a pas de sens.
    CONSTRAINT banniere_fenetre_coherente CHECK (fin IS NULL OR debut IS NULL OR fin > debut)
);

-- La lecture publique ne sort QUE les actives, triées par ordre puis date.
CREATE INDEX IF NOT EXISTS idx_banniere_actives ON banniere (actif, ordre, created_at DESC);
