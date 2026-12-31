-- Suppression DEFINITIVE du volet « campagne » de l'affiche (retire du code en
-- 2026-12-15). L'affiche est revenue a une simple banniere. On retire les
-- colonnes laissees dormantes. `IF EXISTS` rend la migration rejouable.

ALTER TABLE affiche DROP COLUMN IF EXISTS video_url;
ALTER TABLE affiche DROP COLUMN IF EXISTS cible_categorie_id;
ALTER TABLE affiche DROP COLUMN IF EXISTS cible_marque_id;
