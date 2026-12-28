-- V13 — pièces téléversées de la flotte (livreurs et véhicules).
--
-- Les pièces d'une fiche portent DEUX informations distinctes :
--   * un NUMÉRO, déjà stocké en clair sur l'entité (piece_identite, permis,
--     carte_grise, vignette, stationnement) — laissé tel quel ;
--   * un DOCUMENT téléversé, désormais déposé dans media-service par l'admin
--     (l'entité de flotte n'a pas de compte), qui en rend un documentId.
--
-- On range ce documentId dans une colonne *_ref dédiée, À CÔTÉ du numéro : les
-- deux coexistent (« carte grise n° X » + le scan). Les PHOTOS (photo_profil du
-- livreur, photo_ref du véhicule) réutilisent leurs colonnes existantes — elles
-- y rangeaient déjà une URL/référence, elles y rangent maintenant un documentId.
--
-- Colonnes nullables : une fiche sans pièce téléversée reste valide (le dépôt
-- est facultatif et peut venir plus tard). VARCHAR(80) : un UUID de documentId
-- fait 36 caractères, la marge couvre un éventuel préfixe.

ALTER TABLE livreur ADD COLUMN piece_identite_ref VARCHAR(80);
ALTER TABLE livreur ADD COLUMN permis_ref         VARCHAR(80);

ALTER TABLE vehicule ADD COLUMN carte_grise_ref   VARCHAR(80);
ALTER TABLE vehicule ADD COLUMN vignette_ref      VARCHAR(80);
ALTER TABLE vehicule ADD COLUMN stationnement_ref VARCHAR(80);
