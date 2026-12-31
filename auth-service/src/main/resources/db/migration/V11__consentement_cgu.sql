-- Preuve de consentement aux conditions generales d'utilisation.
--
-- La case cochee a l'ecran ne prouvait rien : l'acceptation n'etait conservee
-- nulle part. On la garde desormais ici -- QUAND (terms_accepted_at) et a
-- QUELLE version (terms_version) : une date sans version ne dit pas a quoi la
-- personne a consenti.
--
-- Les deux colonnes sont NULLABLES, et le restent pour les comptes crees avant
-- cette migration : on ne retro-date pas une acceptation qu'on ne peut prouver.
ALTER TABLE users ADD COLUMN IF NOT EXISTS terms_accepted_at TIMESTAMP;
ALTER TABLE users ADD COLUMN IF NOT EXISTS terms_version VARCHAR(32);
