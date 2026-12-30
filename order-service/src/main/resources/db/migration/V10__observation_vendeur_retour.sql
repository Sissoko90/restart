-- ============================================================================
-- order-service V10 — la version du vendeur sur un retour
-- ============================================================================
-- Jusqu'ici la boutique SUBISSAIT l'arbitrage sans y prendre part : elle n'avait
-- ni visibilité ni voix sur les retours de ses commandes. Elle gagne désormais
-- une VOIX, pas un veto — elle peut déposer SA version (et des références de
-- preuves) que Sankadi pèse au moment d'arbitrer. Sankadi tranche toujours seul.
--
-- Trois colonnes, toutes NULLABLES (un retour sans observation vendeur est la
-- norme, pas une anomalie) :
--   observation_vendeur         — le texte déposé par la boutique
--   observation_vendeur_le      — l'horodatage du dépôt
--   observation_vendeur_preuves — les références média des preuves, une par
--                                 ligne (séparateur « \n »). On stocke des
--                                 RÉFÉRENCES, jamais les binaires : media-service
--                                 garde les fichiers, la commande n'en tient
--                                 qu'un pointeur.
--
-- Aucune contrainte CHECK existante de la table `retour` ne porte sur ces
-- colonnes : l'ajout n'entre en conflit avec rien (notamment pas avec
-- retour_decision_complete, qui ne regarde que decide_le).
-- ============================================================================

ALTER TABLE retour ADD COLUMN observation_vendeur TEXT;
ALTER TABLE retour ADD COLUMN observation_vendeur_le TIMESTAMP;
ALTER TABLE retour ADD COLUMN observation_vendeur_preuves TEXT;
