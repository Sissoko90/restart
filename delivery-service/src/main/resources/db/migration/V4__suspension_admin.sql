-- ---------------------------------------------------------------------------
-- V4 : separer la suspension ADMIN de l'interrupteur d'EXPLOITATION du partenaire.
-- ---------------------------------------------------------------------------
-- Avec la flotte en libre-service, le partenaire (dés)active ses propres livreurs
-- et vehicules via definirActifDuPartenaire. Mais `actif` servait deux maitres :
-- une suspension decidee par un administrateur (abus, non-conformite) et le simple
-- interrupteur d'exploitation du partenaire. Rien n'empechait un partenaire de
-- rouvrir, depuis son portail, un livreur qu'un admin venait de suspendre.
--
-- On ajoute donc un marqueur ECRIT PAR L'ADMIN SEUL : suspendu_par_admin. La
-- (dés)activation admin (FleetService.definirActif) le pose a l'inverse de actif
-- (desactiver = suspendre, reactiver = lever). La (dés)activation partenaire
-- (definirActifDuPartenaire) ne le touche jamais et REFUSE de reactiver tant qu'il
-- est a TRUE (0 ligne -> 404 opaque). Un livreur suspendu par l'admin reste donc
-- hors dispatch (candidats filtre deja actif = TRUE) et le partenaire ne peut pas
-- le ressusciter. Defaut FALSE : la flotte existante n'est pas suspendue.
ALTER TABLE livreur  ADD COLUMN suspendu_par_admin BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE vehicule ADD COLUMN suspendu_par_admin BOOLEAN NOT NULL DEFAULT FALSE;
