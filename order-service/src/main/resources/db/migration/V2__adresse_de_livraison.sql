-- ============================================================================
-- L'ADRESSE DE LIVRAISON
-- ============================================================================
-- LE DEFAUT QUE CETTE MIGRATION FERME
--
-- Une commande ne portait AUCUNE adresse. La boutique recevait, par
-- `GET /orders/boutique/commandes`, l'identifiant de l'acheteur, les articles
-- et les montants — et aucun endroit ou envoyer le colis.
--
-- Rien n'echouait. Le passage en caisse rendait 201, la commande naissait
-- A_PAYER, la machine a etats acceptait PREPAREE puis EXPEDIEE. Un colis
-- « expedie » vers nulle part : la place de marche ne pouvait pas livrer, et
-- aucun test, aucune sonde, aucune alerte ne pouvait le dire.
--
-- ============================================================================
-- POURQUOI UN INSTANTANE, ET NON UNE JOINTURE VERS LE PROFIL
-- ============================================================================
-- L'adresse est COPIEE sur la commande, exactement comme le nom et le prix de
-- chaque ligne. Trois raisons, dans l'ordre de gravite :
--
--   1. le profil change. Quelqu'un demenage, et toutes ses commandes passees
--      se mettraient a dire qu'elles ont ete livrees a sa nouvelle adresse.
--      Un litige sur une livraison se tranche sur l'adresse du JOUR de la
--      commande, pas sur celle d'aujourd'hui ;
--   2. on ne livre pas toujours chez soi. Un cadeau, un bureau, un parent :
--      l'adresse de livraison n'est pas une propriete de la personne ;
--   3. order-service ne depend pas de user-service pour lire une commande
--      deja passee. Une panne de user-service ne doit pas empecher une
--      boutique de voir ou envoyer ses colis.
--
-- ============================================================================
-- CE QUI EST OBLIGATOIRE, ET CE QUI NE L'EST PAS
-- ============================================================================
-- Destinataire, telephone, adresse et ville sont NOT NULL. Une commande sans
-- l'un des quatre n'est pas livrable, et la laisser naitre reviendrait a
-- rouvrir le trou que cette migration ferme.
--
-- Le telephone est obligatoire et non optionnel : au Mali, le livreur appelle.
-- Une adresse sans numero, dans une ville sans plan d'adressage complet, est
-- une adresse qu'on ne trouve pas.
--
-- Le code postal est NULL : tous les pays n'en ont pas, et le Mali n'en fait
-- pas usage courant. L'exiger ferait inventer un chiffre.
--
-- Le repere (`instructions`) est NULL et LIBRE : « en face de la mairie »,
-- « portail bleu apres la pharmacie ». C'est souvent la seule chose qui permet
-- de trouver, et aucune liste fermee ne peut la prevoir.
--
-- Il n'y a AUCUNE colonne de frais ni de delai de livraison. Il n'existe pas
-- de service de logistique dans cette plateforme : une colonne
-- `frais_de_port` a zero serait lue comme « livraison gratuite », et une
-- colonne `delai_jours` comme un engagement. Le jour ou la logistique
-- existera, elle apportera ses colonnes avec son service.
-- ============================================================================

ALTER TABLE commande
    ADD COLUMN livraison_destinataire  VARCHAR(120) NOT NULL,
    ADD COLUMN livraison_telephone     VARCHAR(32)  NOT NULL,
    ADD COLUMN livraison_adresse       VARCHAR(255) NOT NULL,
    ADD COLUMN livraison_ville         VARCHAR(80)  NOT NULL,
    ADD COLUMN livraison_code_postal   VARCHAR(16),
    ADD COLUMN livraison_pays          VARCHAR(2)   NOT NULL,
    ADD COLUMN livraison_instructions  VARCHAR(300);

-- Les quatre champs obligatoires ne doivent pas non plus etre VIDES. NOT NULL
-- n'interdit pas la chaine vide, et une chaine vide passerait la validation du
-- schema tout en etant exactement aussi inlivrable qu'un NULL.
ALTER TABLE commande
    ADD CONSTRAINT commande_livraison_renseignee CHECK (
        length(trim(livraison_destinataire)) > 0
        AND length(trim(livraison_telephone)) > 0
        AND length(trim(livraison_adresse)) > 0
        AND length(trim(livraison_ville)) > 0
    );

-- Le pays de livraison est fige comme celui de la commande : deux colonnes et
-- non une, parce qu'elles ne disent pas la meme chose. `pays` est le pays de
-- l'ACHETEUR, qui determine sa portee de catalogue et sa fiscalite ;
-- `livraison_pays` est la destination du colis. Un Malien qui fait livrer au
-- Senegal a deux valeurs differentes, et les confondre donnerait soit la
-- mauvaise portee, soit le mauvais colis.
COMMENT ON COLUMN commande.livraison_pays IS
    'Destination du colis. Distinct de commande.pays, qui est le pays de l''acheteur.';
