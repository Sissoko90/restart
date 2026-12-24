-- ----------------------------------------------------------------------------
-- Libelle lisible de l'auteur, a cote de l'UUID qui fait foi.
--
-- Les colonnes *_par portent le sujet du jeton (un UUID) : stable, unique, non
-- reattribue — l'auteur qui fait foi dans l'audit. Il ne doit jamais etre
-- remplace par un claim d'affichage (email, nom), qui peut changer : cela
-- affaiblirait la non-repudiation.
--
-- On ajoute donc, a COTE, un libelle lisible (email/nom au moment de l'acte),
-- pour que la console nomme une personne sans toucher a l'identite qui fait foi.
-- Nullable : les lignes anterieures n'en ont pas, et elles gardent leur UUID.
-- ----------------------------------------------------------------------------

ALTER TABLE regle_ip ADD COLUMN IF NOT EXISTS pose_par_libelle VARCHAR(255);
ALTER TABLE regle_ip ADD COLUMN IF NOT EXISTS levee_par_libelle VARCHAR(255);

ALTER TABLE pays_bloque ADD COLUMN IF NOT EXISTS bloque_par_libelle VARCHAR(255);
ALTER TABLE pays_bloque ADD COLUMN IF NOT EXISTS levee_par_libelle VARCHAR(255);

COMMENT ON COLUMN regle_ip.pose_par_libelle IS
    'Libelle lisible (email/nom) de l''auteur de la pose, pour affichage. L''auteur qui fait foi est pose_par (UUID).';
COMMENT ON COLUMN pays_bloque.bloque_par_libelle IS
    'Libelle lisible (email/nom) de l''auteur du blocage, pour affichage. L''auteur qui fait foi est bloque_par (UUID).';
