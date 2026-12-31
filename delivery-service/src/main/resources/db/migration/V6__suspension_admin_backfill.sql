-- ---------------------------------------------------------------------------
-- V6 : rattrapage de suspendu_par_admin pour les lignes deja desactivees.
-- ---------------------------------------------------------------------------
-- V4 a ajoute suspendu_par_admin avec DEFAULT FALSE. Les lignes deja actif=FALSE
-- avant V4 heritaient donc de FALSE : un partenaire aurait pu les REACTIVER depuis
-- son portail, effacant une desactivation decidee par un administrateur (echec
-- ouvert). Or, avant le present deploiement, l'interrupteur d'exploitation du
-- partenaire (definirActifDuPartenaire) N'EXISTAIT PAS : toute desactivation
-- existante vient donc d'un administrateur (FleetService.definirActif) ou d'une
-- anonymisation RGPD. On marque donc ces lignes suspendu_par_admin = TRUE : la
-- desactivation echoue desormais fermee, et un admin peut lever ce qui ne doit
-- plus l'etre. (V4 etant deja livree, on rattrape dans une nouvelle migration
-- plutot que de l'editer, pour ne pas casser la validation Flyway.)
UPDATE livreur  SET suspendu_par_admin = TRUE WHERE actif = FALSE;
UPDATE vehicule SET suspendu_par_admin = TRUE WHERE actif = FALSE;
