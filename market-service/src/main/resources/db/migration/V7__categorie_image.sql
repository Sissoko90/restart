-- Image d'illustration sur une catégorie.
--
-- La vitrine affiche les rayons dans « Explorer par rayon ». Une icône + une
-- teinte (V6) suffisent pour un repère sobre ; l'admin veut pouvoir donner à un
-- rayon une VRAIE image, qui remplit la vignette de façon attractive. Quand
-- l'image existe, la tuile l'affiche en plein cadre ; sinon elle retombe sur
-- l'icône + la teinte.
--
-- On ne stocke PAS le binaire : seulement la RÉFÉRENCE media-service (comme le
-- logo d'une boutique). market-service signe ce document_id à la lecture, via
-- `/internal/media/liens` (type IMAGE_CATEGORIE, signable sans propriétaire).
-- La colonne est NULLABLE : une catégorie sans image reste parfaitement valide.
--
-- Même taille que `logo_document_id`/`couverture_document_id` (VARCHAR(64)),
-- pour ne pas diverger des autres références de document du schéma.

ALTER TABLE categorie
    ADD COLUMN image_document_id VARCHAR(64);
