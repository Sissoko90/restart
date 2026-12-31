-- ==========================================================
-- Thèmes / événements saisonniers
-- ==========================================================
-- Le LOOK de chaque thème (couleur d'accent, décor, hero festif, emoji) vit
-- dans le frontend — c'est de la présentation. La base ne porte que son
-- ACTIVATION : l'admin active un thème prédéfini (Noël, CAN, Coupe du monde,
-- Tabaski, fêtes…), lui donne une fenêtre (début/fin) et un message optionnel.
--
-- `id` est l'identifiant du thème prédéfini (« noel », « can »…), pas un UUID :
-- il doit correspondre à un thème connu du frontend. Une seule ligne par thème.
-- ==========================================================

CREATE TABLE IF NOT EXISTS theme_evenement (
    id                VARCHAR(40)  PRIMARY KEY,
    actif             BOOLEAN      NOT NULL DEFAULT FALSE,
    debut             TIMESTAMP,
    fin               TIMESTAMP,
    message_override  VARCHAR(200),
    updated_at        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT theme_fenetre_coherente CHECK (fin IS NULL OR debut IS NULL OR fin > debut)
);
