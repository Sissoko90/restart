-- Codes promo : une reduction sur le total d'une commande.
--
-- Deux portees. PLATEFORME : creee par l'admin, applicable a tout le panier,
-- absorbee par Sankadi. BOUTIQUE : demandee par une boutique pour sa visibilite,
-- applicable a ses seuls articles, absorbee par elle.
--
-- La remise est figee A PART sur la commande (montant_remise + code_promo +
-- remise_source). Elle NE touche PAS la decomposition brute
-- (articles = commission + du, cf. commande_decomposition_boucle) : cet
-- invariant decrit la vente et la commission dessus. Le net reellement verse se
-- derivera au moment du versement (qui n'existe pas encore) : du boutique moins
-- la remise si la boutique finance, net Sankadi moins la remise si Sankadi
-- finance.

CREATE TABLE promo_code (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code             VARCHAR(40)  NOT NULL,
    portee           VARCHAR(16)  NOT NULL,
    boutique_id      UUID,
    type             VARCHAR(16)  NOT NULL,
    valeur           BIGINT       NOT NULL,
    montant_min      BIGINT       NOT NULL DEFAULT 0,
    debut            TIMESTAMP,
    fin              TIMESTAMP,
    actif            BOOLEAN      NOT NULL DEFAULT TRUE,
    usage_max        BIGINT,
    usage_count      BIGINT       NOT NULL DEFAULT 0,
    visible_accueil  BOOLEAN      NOT NULL DEFAULT FALSE,
    statut           VARCHAR(16)  NOT NULL,
    motif_refus      VARCHAR(500),
    demande_par      VARCHAR(100),
    libelle          VARCHAR(120),
    description      VARCHAR(500),
    devise           VARCHAR(8),
    created_at       TIMESTAMP    NOT NULL DEFAULT now(),
    updated_at       TIMESTAMP    NOT NULL DEFAULT now(),

    CONSTRAINT promo_code_code_unique UNIQUE (code),
    CONSTRAINT promo_code_portee_connue CHECK (portee IN ('PLATEFORME', 'BOUTIQUE')),
    CONSTRAINT promo_code_type_connu    CHECK (type IN ('POURCENT', 'FIXE')),
    CONSTRAINT promo_code_statut_connu  CHECK (statut IN ('DEMANDE', 'APPROUVE', 'REFUSE')),
    -- Une remise est une baisse : valeur strictement positive. Un pourcentage
    -- ne depasse pas 100.
    CONSTRAINT promo_code_valeur_positive CHECK (valeur > 0),
    CONSTRAINT promo_code_pourcent_borne
        CHECK (type <> 'POURCENT' OR (valeur >= 1 AND valeur <= 100)),
    CONSTRAINT promo_code_min_positif   CHECK (montant_min >= 0),
    CONSTRAINT promo_code_usage_positif CHECK (usage_count >= 0),
    CONSTRAINT promo_code_usage_max_positif CHECK (usage_max IS NULL OR usage_max > 0),
    -- Un code de boutique DESIGNE une boutique ; un code plateforme n'en
    -- designe aucune.
    CONSTRAINT promo_code_boutique_coherente
        CHECK ((portee = 'BOUTIQUE') = (boutique_id IS NOT NULL)),
    -- Une fenetre fermee va vers l'avant.
    CONSTRAINT promo_code_fenetre_coherente
        CHECK (fin IS NULL OR debut IS NULL OR fin > debut)
);

CREATE UNIQUE INDEX idx_promo_code_code ON promo_code (code);
-- Lecture de l'accueil : codes approuves, visibles, actifs.
CREATE INDEX idx_promo_code_accueil ON promo_code (visible_accueil, statut, actif);
-- File d'approbation de l'admin.
CREATE INDEX idx_promo_code_statut ON promo_code (statut);

-- Le code applique au panier courant. Nul = aucun. Valide a l'affichage et au
-- passage en caisse (un code peut expirer ou atteindre son plafond entre les
-- deux).
ALTER TABLE panier
    ADD COLUMN code_promo VARCHAR(40);

-- La remise figee sur la commande. montant_articles reste BRUT ; l'acheteur
-- paie montant_articles - montant_remise. remise_source dit qui l'absorbe.
ALTER TABLE commande
    ADD COLUMN code_promo     VARCHAR(40),
    ADD COLUMN montant_remise BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN remise_source  VARCHAR(16);

ALTER TABLE commande
    ADD CONSTRAINT commande_remise_positive CHECK (montant_remise >= 0),
    -- Une remise ne depasse jamais ce qui est vendu.
    ADD CONSTRAINT commande_remise_bornee CHECK (montant_remise <= montant_articles),
    -- Une remise non nulle vient d'un code et d'une source connue ; aucune
    -- remise ne s'invente sans code.
    ADD CONSTRAINT commande_remise_tracee
        CHECK (montant_remise = 0
            OR (code_promo IS NOT NULL AND remise_source IN ('PLATEFORME', 'BOUTIQUE')));
