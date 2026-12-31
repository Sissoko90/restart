-- ---------------------------------------------------------------------------
-- V15 : rattrapage RGPD des livreurs DÉJÀ anonymisés.
-- ---------------------------------------------------------------------------
-- À l'origine, anonymiserPour (DeliveryErasureService) n'effaçait que le nom et
-- le téléphone. Les colonnes de fiche ajoutées en V12/V13 — prénom, e-mail,
-- pièce d'identité (numéro + référence média), photo de profil, permis (numéro
-- + référence média) — restaient donc intactes sur les livreurs effacés avant
-- le correctif. C'est de la PII résiduelle : une identité reste reconstituable
-- là où l'article 17 exige qu'elle disparaisse.
--
-- On applique le même effacement, une fois, à toute ligne déjà anonymisée
-- (anonymise_le NON nul). Idempotent : poser NULL sur une colonne déjà NULL ne
-- change rien. On NE touche PAS nom/téléphone (déjà effacés) ni anonymise_le
-- (la date d'effacement, une trace à conserver).
--
-- NB : les FICHIERS média référencés (piece_identite_ref, permis_ref,
-- photo_profil) ne sont pas supprimés par cette migration — SQL ne parle pas à
-- media-service. Leur suppression relève du fan-out d'effacement média et reste
-- un chantier à part (documents de flotte orphelins).
UPDATE livreur
   SET prenom = NULL,
       email = NULL,
       piece_identite = NULL,
       piece_identite_ref = NULL,
       photo_profil = NULL,
       permis = NULL,
       permis_ref = NULL
 WHERE anonymise_le IS NOT NULL;
