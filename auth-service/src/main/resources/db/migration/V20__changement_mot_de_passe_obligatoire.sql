-- Changement de mot de passe obligatoire (réponse à une fuite, compte réinitialisé
-- par un administrateur, mot de passe temporaire…).
--
-- Quand ce drapeau est vrai, la connexion est REFUSÉE (le mot de passe reste
-- valide, mais l'utilisateur doit en poser un nouveau via « mot de passe oublié »
-- avant de pouvoir entrer). Le drapeau est effacé dès qu'un nouveau mot de passe
-- est posé par l'utilisateur (reset / changement).
--
-- Défaut FALSE : les comptes existants ne sont pas affectés par la migration.
-- Le forçage de masse (après fuite) est une action d'administration explicite,
-- pas un effet de bord du déploiement.
ALTER TABLE users
    ADD COLUMN must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
