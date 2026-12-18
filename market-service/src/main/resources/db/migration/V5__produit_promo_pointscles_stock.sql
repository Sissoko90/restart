-- ============================================================================
-- V5 : prix barre (promo) + points-cles + gestion de stock avancee.
--
-- POURQUOI. Trois besoins decides avec le produit :
--
--  1. PRIX BARRE (promo) PAR VARIANTE. Le prix de detail (`prix`) reste ce qui
--     est facture ; `ancien_prix` est le prix de reference barre. On le met sur
--     la VARIANTE (la ou vit deja le prix) et non sur le produit, pour qu'une
--     taille en solde et une autre au plein tarif coexistent. Une promo est une
--     BAISSE : la regle `ancien_prix > prix` est verifiee au service (elle depend
--     du prix de la meme variante, qu'un CHECK de colonne ne voit pas).
--
--  2. POINTS-CLES. Une courte liste de puces mises en avant pres du titre, a cote
--     de la description longue et des caracteristiques (cle/valeur). Une table
--     plutot qu'un JSONB, pour l'ordre (`position`) et la lisibilite.
--
--  3. SEUIL D'ALERTE + HISTORIQUE DE STOCK. `seuil_alerte_stock` par variante
--     (repli applicatif a 5 si NULL) alimente le drapeau « stock faible » de
--     l'onglet Stocks du compte pro. `mouvement_stock` journalise CHAQUE
--     variation (reservation, restitution, ajustement manuel) pour un historique
--     verifiable — ecrit en best-effort, jamais sur le chemin bloquant.
-- ============================================================================

-- ---- produit_variante : prix barre + seuil d'alerte -----------------------
-- `ancien_prix` NULLABLE : pas de promo = pas de prix barre.
-- `seuil_alerte_stock` NULLABLE : le service retombe sur un defaut (5) si absent.
ALTER TABLE produit_variante
    ADD COLUMN ancien_prix        BIGINT,
    ADD COLUMN seuil_alerte_stock INTEGER;

ALTER TABLE produit_variante
    ADD CONSTRAINT produit_variante_ancien_prix_positif
        CHECK (ancien_prix IS NULL OR ancien_prix >= 0),
    ADD CONSTRAINT produit_variante_seuil_positif
        CHECK (seuil_alerte_stock IS NULL OR seuil_alerte_stock >= 0);

-- ---- produit_point_cle : les puces mises en avant -------------------------
CREATE TABLE produit_point_cle (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    produit_id  UUID          NOT NULL REFERENCES produit (id) ON DELETE CASCADE,
    texte       VARCHAR(140)  NOT NULL,
    position    INTEGER       NOT NULL DEFAULT 0,
    created_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_produit_point_cle_produit ON produit_point_cle (produit_id);

-- ---- mouvement_stock : l'historique des variations ------------------------
-- `quantite` est SIGNEE : negative pour une sortie (reservation), positive pour
-- une entree (restitution, reappro). `stock_avant`/`stock_apres` sont des
-- temoins : ils peuvent etre nuls si on n'a pas pu les lire sans cout sur le
-- chemin bloquant. `type` est le nom de l'enum TypeMouvementStock.
CREATE TABLE mouvement_stock (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    variante_id  UUID          NOT NULL REFERENCES produit_variante (id) ON DELETE CASCADE,
    produit_id   UUID,
    boutique_id  UUID,
    type         VARCHAR(20)   NOT NULL,
    quantite     INTEGER       NOT NULL,
    stock_avant  INTEGER,
    stock_apres  INTEGER,
    motif        VARCHAR(200),
    auteur       VARCHAR(80),
    created_at   TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_mouvement_stock_variante ON mouvement_stock (variante_id, created_at DESC);
CREATE INDEX idx_mouvement_stock_boutique ON mouvement_stock (boutique_id, created_at DESC);
