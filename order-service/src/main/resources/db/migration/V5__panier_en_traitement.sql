-- ============================================================================
-- LE PANIER SE FERME ATOMIQUEMENT AU DEPART DU PASSAGE EN CAISSE
-- ============================================================================
-- Jusqu'ici, le panier n'etait marque CONVERTI qu'APRES la reservation du
-- stock et l'ecriture des commandes. Deux POST /orders/commandes concurrents
-- lisaient donc le meme panier OUVERT, reservaient tous deux le stock et
-- creaient chacun leur jeu de commandes -- avec deux usages du code promo pour
-- un seul panier.
--
-- La parade : fermer le panier AU DEPART, par un UPDATE conditionnel
-- (WHERE statut = 'OUVERT'), qui ne peut reussir qu'une fois. Cela introduit un
-- etat transitoire EN_COURS, qu'il faut autoriser dans la contrainte.
--
-- EN_COURS sort aussi le panier de l'index unique partiel
-- panier_un_seul_ouvert_par_acheteur (qui ne porte que sur 'OUVERT') : l'acheteur
-- peut donc s'en constituer un neuf pendant que l'ancien est en caisse, sans
-- collision.

ALTER TABLE panier DROP CONSTRAINT panier_statut_connu;

ALTER TABLE panier ADD CONSTRAINT panier_statut_connu
    CHECK (statut IN ('OUVERT', 'EN_COURS', 'CONVERTI', 'ABANDONNE'));
