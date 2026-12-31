-- ============================================================================
-- order-service V8 — point de livraison sur la commande + outbox order.paid
-- ============================================================================
-- DEUX AJOUTS, tous deux ADDITIFS (aucune ligne ni requete existante touchee).
--
-- 1. LE POINT DE LIVRAISON, FIGE SUR LA COMMANDE
--
--    La commande figeait deja destinataire / telephone / adresse / ville /
--    pays / instructions (V2), mais PAS le point GPS ni le decoupage fin
--    (commune, quartier) : ils etaient resolus a la volee pour calculer le
--    frais (ClientGeo), puis jetes. delivery-service en a besoin pour acheminer
--    et dispatcher : on les fige donc ici, comme le reste de l'adresse. Tous
--    NULLABLE — les commandes anterieures n'en ont pas, et toutes les adresses
--    n'ont pas de commune/quartier.
--
-- 2. L'OUTBOX DE order.paid
--
--    Quand une commande passe PAYEE, delivery doit creer une livraison. Publier
--    sur Kafka depuis la transaction exposerait au defaut classique : la
--    transaction s'engage mais la publication echoue (ou l'inverse). On ecrit
--    donc l'evenement dans `commande_outbox` DANS LA MEME TRANSACTION que le
--    passage PAYEE ; un relais le publie ensuite puis marque `envoye`. Au pire
--    l'evenement part deux fois — delivery est idempotent (inbox + commande_id
--    UNIQUE).
-- ============================================================================

ALTER TABLE commande ADD COLUMN livraison_latitude  DOUBLE PRECISION;
ALTER TABLE commande ADD COLUMN livraison_longitude DOUBLE PRECISION;
ALTER TABLE commande ADD COLUMN livraison_commune   VARCHAR(120);
ALTER TABLE commande ADD COLUMN livraison_quartier  VARCHAR(120);

CREATE TABLE commande_outbox (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    commande_id     UUID NOT NULL,
    type_evenement  VARCHAR(80) NOT NULL,
    topic           VARCHAR(120) NOT NULL,
    cle             VARCHAR(120),
    payload         TEXT NOT NULL,
    envoye          BOOLEAN NOT NULL DEFAULT FALSE,
    envoye_le       TIMESTAMP,
    tentatives      INTEGER NOT NULL DEFAULT 0,
    created_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- Le relais balaye les non-envoyes dans l'ordre d'ecriture.
CREATE INDEX commande_outbox_a_envoyer ON commande_outbox (envoye, created_at);
