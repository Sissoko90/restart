-- ============================================================================
-- Mot de passe OPTIONNEL : les comptes créés par un fournisseur tiers
-- ============================================================================
-- Un compte ouvert par Google, Facebook ou Apple n'a PAS de mot de passe — il
-- s'authentifie chez le fournisseur. Le code le prévoit déjà :
-- `OAuth2ServiceImpl` construit l'utilisateur avec `passwordHash(null)`, et les
-- parcours sensibles (changement de mot de passe, changement de contact)
-- refusent explicitement un compte sans mot de passe avec `VAL_6009`.
--
-- Mais la colonne portait `NOT NULL` depuis V1 : l'INSERT d'un compte OAuth2
-- échouait donc sur la contrainte, APRÈS un échange de jeton réussi — une
-- erreur 500 (SYS_5001) au dernier moment du parcours social, là où tout le
-- reste avait abouti.
--
-- On relâche la contrainte. L'unicité et les autres garanties restent ; seul
-- « un compte doit avoir un mot de passe » tombe, parce que ce n'est pas vrai
-- pour un compte social.
-- ============================================================================

ALTER TABLE users
    ALTER COLUMN password_hash DROP NOT NULL;

COMMENT ON COLUMN users.password_hash IS
    'Empreinte du mot de passe. NULL pour un compte cree par un fournisseur tiers (OAuth2), qui n en a pas.';
