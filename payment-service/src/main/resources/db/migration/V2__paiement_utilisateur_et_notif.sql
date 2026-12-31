-- ==========================================================
-- V2 : proprietaire du paiement + recherche par notif_token
-- ==========================================================
-- utilisateur_id : pose a l'initiation par l'appelant de confiance
--   (order-service, via /internal). payment-service reste agnostique au domaine
--   mais peut ainsi refuser GET /payments/{id} a quelqu'un d'autre que le
--   proprietaire (protection IDOR : 404 sur un paiement qui n'est pas le sien).
--   Nullable : un paiement initie par un service sans utilisateur reste possible.
ALTER TABLE payment ADD COLUMN IF NOT EXISTS utilisateur_id VARCHAR(64);

-- Le webhook Orange arrive avec le notif_token : on retrouve le paiement par la.
-- Index non unique (defensif) ; la logique verifie l'egalite exacte du jeton.
CREATE INDEX IF NOT EXISTS idx_payment_notif_token ON payment (notif_token);
