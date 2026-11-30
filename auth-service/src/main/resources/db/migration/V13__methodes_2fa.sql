-- Methodes de second facteur activees par compte.
--
-- Par defaut aucun 2FA : connexion = identifiant + mot de passe. Un compte peut
-- activer SMS et/ou e-mail (le TOTP a deja sa colonne totp_enabled). auth-service
-- lit ces drapeaux a la connexion, SANS appel a un autre service : le 2FA est son
-- bounded context (il detient deja le secret TOTP et la regle du second facteur).
--
-- NOT NULL DEFAULT FALSE : R2DBC ecrit toutes les proprietes mappees, y compris
-- a null ; le defaut cote colonne couvre les lignes existantes, et l'entite pose
-- false via @Builder.Default pour les nouvelles.
ALTER TABLE users ADD COLUMN IF NOT EXISTS twofa_sms_enabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS twofa_email_enabled BOOLEAN NOT NULL DEFAULT FALSE;
