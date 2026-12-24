-- La colonne etait trop etroite pour sa PROPRE enumeration.
--
-- `biometric_type` etait en varchar(20), mais l'enum BiometricType porte la
-- valeur `PLATFORM_AUTHENTICATOR` (22 caracteres) — celle que le front envoie
-- par defaut a l'enrolement. L'INSERT echouait avec Postgres 22001
-- (« value too long for type character varying(20) »), remonte en 500 a
-- l'ecran. Aucune valeur plus courte n'etait touchee, d'ou un defaut invisible
-- jusqu'au premier enrolement par authentificateur de plateforme.
--
-- On elargit a 30 : couvre les 22 caracteres avec une marge, sans contrainte
-- nouvelle. Elargir un varchar ne tronque ni ne reecrit aucune ligne existante.
ALTER TABLE biometric_credentials
    ALTER COLUMN biometric_type TYPE VARCHAR(30);
