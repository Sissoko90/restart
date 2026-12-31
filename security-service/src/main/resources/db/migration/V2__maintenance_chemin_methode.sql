-- ----------------------------------------------------------------------------
-- Maintenance par endpoint : chemin + methode
-- ----------------------------------------------------------------------------
-- La table ne portait qu'un service : couper, c'etait couper le service ENTIER.
-- Une mise a jour touche pourtant souvent une seule surface (la creation d'une
-- commande, le depot d'un media) pendant que le reste doit continuer de
-- repondre. On ajoute donc deux colonnes OPTIONNELLES :
--
--   chemin   motif de chemin dans les coordonnees de la documentation OpenAPI
--            du service (ex. /admin/accounts/{id}/unlock), NULL = service entier.
--   methode  methode HTTP ciblee (GET, POST...), ou '*' pour toutes. NULL quand
--            chemin est NULL (une coupure de service entier n'a pas de methode).
--
-- Nullables, et c'est le point : une ligne sans chemin reste une coupure de
-- service entier, exactement comme avant cette migration. Les fenetres deja
-- enregistrees gardent donc leur sens, sans reprise de donnees.
--
-- L'index idx_maintenance_actives (service, WHERE levee_le IS NULL) n'est PAS
-- unique : plusieurs regles actives pour un meme service sont permises — c'est
-- precisement ce que « par endpoint » exige. Il reste utile tel quel.

ALTER TABLE fenetre_maintenance
    ADD COLUMN IF NOT EXISTS chemin  VARCHAR(200),
    ADD COLUMN IF NOT EXISTS methode VARCHAR(10);

COMMENT ON COLUMN fenetre_maintenance.chemin IS
    'Motif de chemin (coordonnees OpenAPI du service), NULL = service entier.';
COMMENT ON COLUMN fenetre_maintenance.methode IS
    'Methode HTTP ciblee ou ''*'' ; NULL quand chemin est NULL.';
