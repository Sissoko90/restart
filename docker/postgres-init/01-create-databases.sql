-- ==========================================================
-- Bases de données de la plateforme
-- ==========================================================
-- Exécuté automatiquement au PREMIER démarrage du conteneur
-- PostgreSQL (docker-entrypoint-initdb.d). Si le volume existe
-- déjà, ce script n'est PAS rejoué : supprimer le volume pour
-- repartir de zéro.
--
-- Les schémas eux-mêmes sont créés par Flyway au démarrage de
-- chaque service ; ici on ne crée que les bases.
-- ==========================================================

CREATE DATABASE auth_service_db;
CREATE DATABASE interface_db;
CREATE DATABASE user_service_db;
CREATE DATABASE setting_service_db;

-- Base de la politique de sécurité.
--
-- SEPAREE de setting_service_db, et pas par habitude : les deux services ont
-- des droits d'accès et des cycles de vie distincts, et c'est la raison pour
-- laquelle la migration qui a déplacé la politique hors de setting-service ne
-- pouvait pas copier les surcharges existantes — aucune requête SQL ne traverse
-- deux bases.
CREATE DATABASE security_service_db;

-- Base des notifications.
--
-- Ajoutee en meme temps que l'entree de notification-service dans le reacteur.
-- ModuleLivrableTest.chaqueBaseEstCreee a refuse le build tant qu'elle
-- manquait, et c'est exactement son role : la configuration nommait
-- notification_service_db, ce script ne la creait pas, et Flyway aurait echoue
-- au demarrage sur « database does not exist » — un module tout vert et
-- incapable de demarrer.
CREATE DATABASE notification_service_db;

-- Base de la place de marche.
--
-- Ajoutee en meme temps que market-service, et dans le meme mouvement que son
-- entree dans le reacteur : le garde-fou chaqueBaseEstCreee a refuse le build
-- tant qu'elle manquait. C'est la deuxieme fois qu'il rend ce service, et la
-- lecon est la meme — un module peut etre tout vert et incapable de demarrer.
CREATE DATABASE market_service_db;
CREATE DATABASE order_service_db;

-- Base du paiement.
--
-- Ajoutee avec payment-service (service de BASE, commun au socle et aux
-- projets). Meme garde-fou, meme lecon : chaqueBaseEstCreee a refuse le build
-- tant que payment_service_db, nommee dans payment-service-dev.yml, manquait
-- ici — Flyway aurait echoue au demarrage sur « database does not exist ».
CREATE DATABASE payment_service_db;

-- Base de la livraison.
--
-- Ajoutee avec delivery-service (P2 : une commande payee produit une livraison).
-- Meme garde-fou, meme lecon : chaqueBaseEstCreee refuse le build tant que
-- delivery_service_db, nommee dans delivery-service-dev.yml, manque ici — Flyway
-- echouerait au demarrage sur « database does not exist ». PAS de PostGIS :
-- delivery stocke des instantanes + numeriques, geo reste proprietaire de la
-- geometrie, sur son conteneur dedie.
CREATE DATABASE delivery_service_db;

-- Base de l'analytics (P5 : ingestion d'evenements, faits d'achat, popularite).
--
-- Ajoutee avec analytics-service. Meme garde-fou, meme lecon : chaqueBaseEstCreee
-- refuse le build tant qu'analytics_service_db, nommee dans
-- analytics-service-dev.yml, manque ici — Flyway echouerait au demarrage sur
-- « database does not exist ». Sur le postgres PRINCIPAL (comme order/market/
-- delivery) : PAS de PostGIS, analytics ne stocke aucune geometrie.
CREATE DATABASE analytics_service_db;
