-- ============================================================================
-- Changement d'adresse électronique : l'adresse en attente
-- ============================================================================
-- Jumeau de V7 (changement de numéro), pour l'adresse. Remplacer son e-mail
-- demande deux étapes, et un état entre les deux : la nouvelle adresse, pas
-- encore prouvée.
--
-- Même raison qu'au numéro : écrire directement la nouvelle adresse sur
-- présentation du mot de passe accepterait une faute de frappe, qui couperait
-- la récupération de compte par courriel. Le code part donc à la NOUVELLE
-- adresse, et lui seul prouve qu'on la détient. Tant qu'il n'est pas confirmé,
-- le compte garde l'ancienne : l'opération s'annule par l'inaction.
--
-- L'état EXPIRE, pour la même raison qu'au numéro : une demande abandonnée se
-- ferait sinon activer par un code intercepté bien plus tard. La demande n'est
-- PAS supprimée à l'expiration — c'est la lecture qui refuse.
-- ============================================================================

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS email_en_attente           VARCHAR(100);

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS email_en_attente_jusqu_a   TIMESTAMP;

-- Index partiel sur les seules demandes en cours : il sert la vérification
-- d'unicité (une adresse en attente sur un compte ne doit pas être confirmée
-- sur un autre). Sans le prédicat, l'index porterait une ligne par compte pour
-- une colonne presque toujours nulle.
CREATE INDEX IF NOT EXISTS idx_users_email_en_attente
    ON users (email_en_attente)
    WHERE email_en_attente IS NOT NULL;

COMMENT ON COLUMN users.email_en_attente IS
    'Nouvelle adresse, pas encore prouvee. Le compte garde l ancienne jusqu a confirmation.';
COMMENT ON COLUMN users.email_en_attente_jusqu_a IS
    'Echeance de la demande. Une attente sans fin se ferait activer par un code intercepte plus tard.';
