-- Evenements commerciaux + calendrier (type « calendrier de l'avent ».)
--
-- Un EVENEMENT est une periode commerciale (ex. « Decembre magique ») porteuse
-- d'une image, d'une fenetre (debut/fin) et d'un statut DERIVE a la lecture.
-- Il est joignable publiquement par son SLUG (derive du nom, unique).
--
-- Chaque JOURNEE est une « case » du calendrier : une date simple (`jour`) ou
-- une plage (`jour`..`jour_fin`, type « 10-11 »), avec son titre, sa description,
-- son lien et un ciblage TRANSVERSE (categorie/marque du catalogue). Comme pour
-- l'affiche/la campagne, le ciblage ne porte PAS de cle etrangere : categorie et
-- marque vivent dans market-service (base distincte). On ne stocke ici que
-- l'intention ; le frontend charge les produits a la volee depuis le catalogue.
--
-- L'image n'est pas stockee : seule la REFERENCE `image_document_id` est
-- persistee, et l'URL est signee a la lecture via media-service (meme mecanisme
-- que l'affiche).

CREATE TABLE IF NOT EXISTS evenement (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    nom                VARCHAR(160) NOT NULL,
    slug               VARCHAR(160) NOT NULL UNIQUE,
    description        TEXT,
    debut              TIMESTAMP,
    fin                TIMESTAMP,
    image_document_id  VARCHAR(64),
    actif              BOOLEAN      NOT NULL DEFAULT TRUE,
    position           INTEGER      NOT NULL DEFAULT 0,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT evenement_fenetre_coherente CHECK (fin IS NULL OR debut IS NULL OR fin > debut)
);

-- Les cases du calendrier, rattachees a un evenement (effacees avec lui).
CREATE TABLE IF NOT EXISTS journee_evenement (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    evenement_id       UUID NOT NULL REFERENCES evenement(id) ON DELETE CASCADE,
    jour               DATE NOT NULL,
    -- null = journee simple ; sinon plage (ex. « 10-11 »).
    jour_fin           DATE,
    titre              VARCHAR(160),
    description        TEXT,
    lien               VARCHAR(500),
    -- Ciblage TRANSVERSE (market-service), SANS cle etrangere.
    cible_categorie_id UUID,
    cible_marque_id    UUID,
    image_document_id  VARCHAR(64),
    actif              BOOLEAN  NOT NULL DEFAULT TRUE,
    ordre              INTEGER  NOT NULL DEFAULT 0,
    created_at         TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Lecture du detail : les journees d'un evenement, triees par ordre puis jour.
CREATE INDEX idx_journee_evenement ON journee_evenement (evenement_id, ordre, jour);
