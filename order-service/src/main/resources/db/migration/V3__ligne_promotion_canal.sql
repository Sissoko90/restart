-- Promotion et canal sur la ligne de commande.
--
-- Pourquoi sur la LIGNE, et renseigne a l'achat : « cette vente etait-elle sous
-- promotion ? par quel canal (detail/gros) ? » ne peut pas se relire plus tard
-- sur la variante, qui aura change de prix, de promo ou d'ouverture. On fige
-- donc l'etat au moment de l'achat, comme on fige deja le nom et le prix.
--
-- market-service est le seul a decider du prix applique (methode `tarifer`) ;
-- c'est donc lui qui remplit ces valeurs, transmises dans la reponse de
-- reservation, puis figees ici par order-service.
--
-- Les lignes ANTERIEURES a cette migration prennent les defauts : hors promo,
-- canal DETAIL. Les axes « sous promotion » et « detail/gros » se remplissent
-- donc au fil des ventes FUTURES — assume.

ALTER TABLE commande_ligne
    ADD COLUMN sous_promotion boolean   NOT NULL DEFAULT false,
    ADD COLUMN canal          varchar(16) NOT NULL DEFAULT 'DETAIL',
    ADD COLUMN prix_reference bigint;

-- Le canal est l'un des deux connus (meme discipline que `statut`).
ALTER TABLE commande_ligne
    ADD CONSTRAINT commande_ligne_canal_connu
        CHECK (canal IN ('DETAIL', 'GROS'));

-- Coherence de la promotion : si la ligne est sous promotion, elle porte un
-- prix de reference (l'ancien prix barre) STRICTEMENT superieur au prix paye —
-- une promo est une baisse. market-service garantit deja cet invariant ; la
-- contrainte le documente et refuse une ligne incoherente.
ALTER TABLE commande_ligne
    ADD CONSTRAINT commande_ligne_promo_coherente
        CHECK (
            NOT sous_promotion
            OR (prix_reference IS NOT NULL AND prix_reference > prix_unitaire)
        );
