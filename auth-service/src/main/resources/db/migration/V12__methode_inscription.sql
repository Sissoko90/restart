-- Methode d'inscription du compte.
--
-- Par ou la personne s'est inscrite : PHONE, EMAIL, ou le nom d'un fournisseur
-- tiers (GOOGLE, FACEBOOK...). Le serveur la deduit de l'endpoint appele ; le
-- client ne l'envoie pas. Nullable, et nul pour les comptes anterieurs : on ne
-- devine pas apres coup par ou ils se sont inscrits.
ALTER TABLE users ADD COLUMN IF NOT EXISTS registration_method VARCHAR(32);
