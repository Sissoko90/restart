-- Regroupe les commandes d'un meme passage en caisse.
--
-- Un panier produit N commandes (une par boutique) mais ne consomme l'usage
-- d'un code promo qu'UNE fois. Sans regroupement, l'annulation restituait
-- l'usage commande par commande : on rendait donc l'usage plusieurs fois, et
-- un acheteur pouvait contourner le plafond d'un code en annulant une
-- sous-commande tout en gardant les autres remisees.
--
-- passage_id relie les commandes d'un meme passage. L'usage n'est restitue
-- qu'au moment ou la DERNIERE commande remisee du passage est annulee.
-- Nul pour les commandes creees avant cette migration (aucune restitution
-- retroactive : elles n'en avaient pas non plus avant).
ALTER TABLE commande ADD COLUMN passage_id UUID;

CREATE INDEX idx_commande_passage ON commande (passage_id);
