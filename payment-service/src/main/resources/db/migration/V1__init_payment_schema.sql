-- ==========================================================
-- payment-service : schéma initial PostgreSQL
-- ==========================================================
-- payment_provider : la POLITIQUE (activé/défaut/ordre/bornes) de chaque
--   fournisseur. AUCUN secret ici — les clés vivent en environnement.
-- payment : les transactions. reference_unique est notre order_id envoyé au
--   fournisseur, UNIQUE par tentative (Orange refuse un order_id déjà vu, 1204).
-- ==========================================================

CREATE TABLE IF NOT EXISTS payment_provider (
    code         VARCHAR(30)  PRIMARY KEY,
    libelle      VARCHAR(100) NOT NULL,
    actif        BOOLEAN      NOT NULL DEFAULT FALSE,
    defaut       BOOLEAN      NOT NULL DEFAULT FALSE,
    ordre        INT          NOT NULL DEFAULT 0,
    devise       VARCHAR(10),
    montant_min  NUMERIC(14,2),
    montant_max  NUMERIC(14,2),
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS payment (
    id                UUID         PRIMARY KEY,
    commande_id       VARCHAR(100) NOT NULL,
    provider          VARCHAR(30)  NOT NULL,
    reference_unique  VARCHAR(120) NOT NULL,
    montant           NUMERIC(14,2) NOT NULL,
    devise            VARCHAR(10)  NOT NULL,
    statut            VARCHAR(20)  NOT NULL,
    pay_token         VARCHAR(255),
    notif_token       VARCHAR(255),
    txnid             VARCHAR(100),
    payment_url       TEXT,
    created_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_payment_reference_unique ON payment (reference_unique);
CREATE INDEX IF NOT EXISTS idx_payment_commande ON payment (commande_id);

-- Les trois fournisseurs connus, TOUS INACTIFS : on les active depuis l'admin
-- une fois leurs secrets renseignés en environnement. Devise par défaut XOF
-- (zone UEMOA — Orange/Moov Afrique) ; ajustable par fournisseur.
INSERT INTO payment_provider (code, libelle, actif, defaut, ordre, devise) VALUES
    ('ORANGE_MONEY', 'Orange Money',             FALSE, FALSE, 1, 'XOF'),
    ('MOOV',         'Moov Money',               FALSE, FALSE, 2, 'XOF'),
    ('STRIPE',       'Carte bancaire (Stripe)',  FALSE, FALSE, 3, 'XOF')
ON CONFLICT (code) DO NOTHING;
