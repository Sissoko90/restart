-- ==========================================================
-- Termes de recherche : compteur des requêtes du catalogue
-- ==========================================================
-- Les « mots les plus recherchés » affichés sous la barre de recherche doivent
-- venir de VRAIES recherches, pas d'une liste figée. On compte ici chaque terme
-- saisi par les visiteurs (normalisé en minuscules, sans espaces superflus).
--
-- L'écriture est best-effort et hors du chemin de réponse : compter une
-- recherche ne doit jamais ralentir ni faire échouer la recherche elle-même.
-- ==========================================================

CREATE TABLE IF NOT EXISTS recherche_terme (
    terme          VARCHAR(100) PRIMARY KEY,
    compteur       BIGINT       NOT NULL DEFAULT 0,
    mis_a_jour_le  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Lecture du « top » : triée par compteur décroissant.
CREATE INDEX IF NOT EXISTS idx_recherche_terme_compteur ON recherche_terme (compteur DESC);
