-- Marqueur d'invitation EN ATTENTE : l'echeance du lien de definition de mot
-- de passe envoye a un compte cree SANS mot de passe (mode invitation).
--
-- Regle appliquee : « quand on creer un utilisateur et lui envoye un lien pour
-- changer le mot de passe si le delai de token expire que sans que
-- l'utilisateur n'effectue qu'il soit automatiquent supprimer ». Le
-- planificateur NettoyageInvitationsExpirees balaye cette colonne et supprime
-- les comptes dont l'invitation a expire SANS avoir ete honoree.
--
-- NON NULLE uniquement pour une invitation EN ATTENTE. NULL partout ailleurs :
--   - un compte normal (mode standard, mot de passe fourni) ne la pose jamais ;
--   - un SUPER_ADMIN (seeder de deploiement) ne passe pas par l'invitation ;
--   - une invitation DEJA completee la remet a NULL a la definition du mot de
--     passe.
-- La requete de nettoyage exige « invitation_expires_at IS NOT NULL » : un
-- compte a NULL est donc hors de portee PAR CONSTRUCTION, jamais supprimable
-- par ce balayage.
ALTER TABLE users ADD COLUMN IF NOT EXISTS invitation_expires_at TIMESTAMP NULL;

-- Index partiel : le balayage ne lit QUE les invitations en attente, une
-- fraction minime de la table. L'index ne porte que ces lignes, pas les
-- millions de comptes normaux dont la colonne est NULL.
CREATE INDEX IF NOT EXISTS idx_users_invitation_expires_at
    ON users (invitation_expires_at)
    WHERE invitation_expires_at IS NOT NULL;
