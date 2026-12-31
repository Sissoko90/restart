-- Évaluation d'un livreur par le client, après une livraison terminée.
--
-- Quatre critères notés de 1 à 5 — propreté, satisfaction de la livraison,
-- respect du délai, habillement — plus une note globale (leur moyenne) et un
-- commentaire libre. UNE évaluation par livraison (le client ne note qu'une
-- fois la course qu'il a reçue), garantie par l'unicité sur delivery_id.
--
-- Les notes sont des entiers bornés en base (CHECK) : une note hors 1..5 est un
-- défaut de l'appelant, refusé au plus près de la donnée, pas seulement en amont.
CREATE TABLE evaluation_livreur (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id        UUID NOT NULL,
    livreur_id         UUID NOT NULL,
    auth_user_id       VARCHAR(255) NOT NULL,
    note_proprete      SMALLINT NOT NULL,
    note_satisfaction  SMALLINT NOT NULL,
    note_delai         SMALLINT NOT NULL,
    note_habillement   SMALLINT NOT NULL,
    note_globale       NUMERIC(3, 2) NOT NULL,
    commentaire        TEXT,
    created_at         TIMESTAMP NOT NULL DEFAULT now(),
    updated_at         TIMESTAMP NOT NULL DEFAULT now(),
    CONSTRAINT uq_eval_delivery UNIQUE (delivery_id),
    CONSTRAINT ck_eval_proprete CHECK (note_proprete BETWEEN 1 AND 5),
    CONSTRAINT ck_eval_satisfaction CHECK (note_satisfaction BETWEEN 1 AND 5),
    CONSTRAINT ck_eval_delai CHECK (note_delai BETWEEN 1 AND 5),
    CONSTRAINT ck_eval_habillement CHECK (note_habillement BETWEEN 1 AND 5)
);

-- Le résumé par livreur (moyennes + avis récents) est le chemin le plus lu.
CREATE INDEX ix_eval_livreur ON evaluation_livreur (livreur_id);
