-- Le frais de livraison, facture en plus des articles.
--
-- Fige a la creation de la commande, calcule cote serveur par geo-service
-- (zone + bareme, distance boutique -> destination) : jamais une valeur venue
-- du navigateur. Entier (XOF n'a pas de centimes).
--
-- NOT NULL DEFAULT 0 : les commandes anterieures a cette facturation portent 0,
-- ce qui est exact pour elles (elles n'ont jamais facture de livraison). Ce qui
-- est interdit, c'est qu'une commande NOUVELLE naisse a 0 par defaut silencieux
-- faute d'avoir pu calculer le frais : ce refus est tenu cote service, pas par
-- le schema.
--
-- Ce que l'acheteur paie = montant_articles - montant_remise + frais_livraison.
ALTER TABLE commande
    ADD COLUMN frais_livraison BIGINT NOT NULL DEFAULT 0;
