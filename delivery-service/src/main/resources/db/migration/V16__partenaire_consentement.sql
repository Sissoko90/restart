-- ============================================================================
-- Consentement aux conditions du partenariat de livraison
--
-- Avant de devenir partenaire, le demandeur doit LIRE et ACCEPTER les conditions
-- du partenariat. On enregistre la preuve, exactement comme la boutique le fait
-- pour ses CGV (market-service V4) : QUI (déjà porté par `auth_user_id` sur la
-- ligne), QUELLE VERSION du texte, et QUAND.
--
-- Les deux colonnes sont NULLABLES par choix : les partenaires enregistrés avant
-- cette fonctionnalité n'ont pas de consentement rétroactif, et le contrôle de
-- version n'est imposé qu'au DÉPÔT d'une nouvelle demande (AdhesionPartenaireService).
-- ============================================================================

ALTER TABLE partenaire ADD COLUMN conditions_version      VARCHAR(32);
ALTER TABLE partenaire ADD COLUMN conditions_acceptees_le TIMESTAMP;
