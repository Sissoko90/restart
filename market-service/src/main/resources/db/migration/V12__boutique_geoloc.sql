-- Géolocalisation de la boutique : le point d'où partent ses livraisons.
--
-- Le calcul de frais « à la Uber » (par kilométrage / par paliers de distance)
-- mesure la distance DEPUIS la boutique jusqu'au point de livraison. Il faut
-- donc une origine faisant autorité : la position que le vendeur pose lui-même
-- sur une carte dans ses réglages.
--
-- Nullables : les boutiques déjà ouvertes n'ont pas de position tant que leur
-- propriétaire ne l'a pas renseignée. Tant qu'elle manque, seul le mode FORFAIT
-- (frais fixe par zone) reste calculable ; les modes par distance l'exigent.
ALTER TABLE boutique
    ADD COLUMN latitude  DOUBLE PRECISION,
    ADD COLUMN longitude DOUBLE PRECISION;
