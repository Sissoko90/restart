-- Consentement aux CONDITIONS GENERALES DE VENTE + politique de SanKadi, requis
-- a l'ouverture d'une boutique (compte pro).
--
-- POURQUOI EN BASE : c'est une preuve a valeur juridique. On conserve QUI (la
-- ligne porte deja auth_user_id), QUELLE VERSION du texte a ete acceptee, et
-- QUAND. Sans la version, « a accepte les conditions » ne dit pas lesquelles : un
-- texte revise plus tard rendrait la preuve ambigue.
--
-- Les colonnes sont NULLABLES : les boutiques creees AVANT cette fonctionnalite
-- n'ont pas de consentement enregistre, et on ne peut pas en inventer un
-- retroactivement. Le code EXIGE le consentement a la CREATION (nouvelles
-- boutiques), pas sur l'existant.
ALTER TABLE boutique ADD COLUMN conditions_version VARCHAR(32);
ALTER TABLE boutique ADD COLUMN conditions_acceptees_le TIMESTAMP;
