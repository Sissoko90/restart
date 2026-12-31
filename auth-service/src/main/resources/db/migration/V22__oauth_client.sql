-- ---------------------------------------------------------------------------
-- Clients OAuth2 « machine à machine » (flot client_credentials, RFC 6749 §4.4)
-- ---------------------------------------------------------------------------
--
-- Un client OAuth2 est un SYSTÈME, pas une personne : un partenaire, un script,
-- un service tiers qui appelle l'API sans utilisateur derrière. Il s'authentifie
-- par un couple identifiant/secret et reçoit, en échange, un jeton d'accès de
-- courte durée portant ses SCOPES — les seules routes qu'il a le droit d'atteindre.
--
-- Le secret n'est JAMAIS stocké en clair : seule son empreinte BCrypt est gardée,
-- comme pour un mot de passe (IMotDePasseService, force 12). La colonne s'appelle
-- donc explicitement `client_secret_hash` pour qu'aucune relecture du schéma ne
-- laisse croire qu'un secret y dort en clair.
--
-- `scopes` liste, séparés par une espace (convention OAuth2 du claim `scope`), les
-- scopes que ce client PEUT demander. Une demande d'un scope hors de cette liste
-- est refusée (invalid_scope) : le client ne s'accorde jamais un droit lui-même.
--
-- CE FICHIER NE CRÉE AUCUNE LIGNE. Une migration Flyway s'exécute dans TOUS les
-- environnements, prod comprise : y insérer un client de démonstration au secret
-- connu ouvrirait une porte dérobée permanente en production. L'amorce du client
-- démo est donc portée par OAuthDemoClientSeeder — gardé par `app.seeders.enabled`
-- et par la présence de `oauth2.demo-client.*` en configuration (fournie en DEV
-- seulement, comme les identifiants SUPER_ADMIN). Sans cette configuration, aucun
-- client n'est créé.

CREATE TABLE oauth_client (
    id                 VARCHAR(36)  PRIMARY KEY,
    client_id          VARCHAR(128) NOT NULL,
    client_secret_hash VARCHAR(100) NOT NULL,
    nom                VARCHAR(255),
    -- Scopes AUTORISÉS pour ce client, séparés par une espace (ex. « market:read »).
    scopes             VARCHAR(1024) NOT NULL DEFAULT '',
    actif              BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Recherche par identifiant à chaque délivrance de jeton : indexée et unique.
-- Unique car `client_id` EST l'identité : deux lignes de même id rendraient la
-- résolution du secret non déterministe.
CREATE UNIQUE INDEX ux_oauth_client_client_id ON oauth_client (client_id);
