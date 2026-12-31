-- Image de hero personnalisée pour un thème/événement.
--
-- En plus du look prédéfini (dégradé), l'admin peut téléverser une VRAIE image
-- de hero/header pour l'événement. On ne stocke que la RÉFÉRENCE media-service
-- (comme un logo de boutique) ; setting-service la signe à la lecture.
-- NULLABLE : sans image, le hero garde son dégradé prédéfini.

ALTER TABLE theme_evenement
    ADD COLUMN hero_document_id VARCHAR(64);
