-- Affiches de l'accueil : le carrousel promotionnel riche (image + titre).
--
-- Meme patron que `banniere` (bandeau texte), mais une affiche porte une IMAGE
-- pleine largeur, un titre et un sous-titre : c'est la « pub » qui defile en
-- tete de l'accueil. Plusieurs coexistent ; le site fait tourner celles qui
-- sont `actif` ET dans leur fenetre (`debut`/`fin`), triees par `ordre`.
--
-- L'image n'est pas stockee ici : seule la REFERENCE `image_document_id` est
-- persistee, et l'URL est signee a la lecture via media-service (meme mecanisme
-- que la banniere).

CREATE TABLE IF NOT EXISTS affiche (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    titre              VARCHAR(120) NOT NULL,
    sous_titre         VARCHAR(200),
    lien               VARCHAR(500),
    ton                VARCHAR(20)  NOT NULL DEFAULT 'promo',
    actif              BOOLEAN      NOT NULL DEFAULT TRUE,
    ordre              INTEGER      NOT NULL DEFAULT 0,
    debut              TIMESTAMP,
    fin                TIMESTAMP,
    image_document_id  VARCHAR(64),
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT affiche_fenetre_coherente CHECK (fin IS NULL OR debut IS NULL OR fin > debut)
);

-- Lecture publique : actives, triees par ordre puis date.
CREATE INDEX idx_affiche_actives ON affiche (actif, ordre, created_at DESC);
