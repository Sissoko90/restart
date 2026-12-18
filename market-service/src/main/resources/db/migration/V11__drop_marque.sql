-- Suppression DEFINITIVE du concept Marque (retire du code en 2026-12-15).
--
-- L'utilisateur ne veut plus de marques. On supprime maintenant les objets de
-- base laisses dormants : la colonne de rattachement d'abord (ce qui retire sa
-- cle etrangere et son index), puis la galerie, puis le referentiel.
-- `IF EXISTS` rend la migration rejouable sans erreur.

ALTER TABLE produit DROP COLUMN IF EXISTS marque_id;
DROP TABLE IF EXISTS marque_image;
DROP TABLE IF EXISTS marque;
