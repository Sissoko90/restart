-- L'affiche de l'accueil devient une « campagne programmee ».
--
-- Trois ajouts, tous OPTIONNELS, pour enrichir l'affiche sans casser l'existant
-- (fenetre debut/fin et tri par ordre inchanges) :
--   * video_url          : une video de campagne (teaser) a cote de l'image.
--   * cible_categorie_id : la campagne cible une CATEGORIE du catalogue.
--   * cible_marque_id    : la campagne cible une MARQUE du catalogue.
--
-- PAS de contrainte de cle etrangere : le ciblage est TRANSVERSE. La categorie
-- et la marque vivent dans market-service (base distincte) ; setting-service ne
-- connait que leur identifiant. Les produits associes a la campagne ne sont donc
-- PAS materialises ici : le frontend les charge a la volee depuis le catalogue
-- (market-service) a partir de la categorie/marque ciblee. Ce module ne stocke
-- que l'intention de ciblage, jamais une copie du catalogue.

ALTER TABLE affiche ADD COLUMN video_url           VARCHAR(500);
ALTER TABLE affiche ADD COLUMN cible_categorie_id  UUID;
ALTER TABLE affiche ADD COLUMN cible_marque_id     UUID;
