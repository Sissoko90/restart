-- ==========================================================
-- Piste de pain DURABLE : le trajet reellement parcouru par le livreur.
-- ==========================================================
-- Le suivi temps reel vit en Redis et EXPIRE a la fin de la course (TTL). Cette
-- table conserve le chemin au-dela, pour ce qui a besoin de survivre au direct :
-- le REJEU d'un trajet, le LITIGE (« le colis n'est jamais arrive »), la preuve
-- de passage.
--
-- POURQUOI UNE TABLE, ALORS QUE LE DIRECT EST EN REDIS
-- ---------------------------------------------------
-- Le refus d'ecrire chaque point GPS en base tient pour le DIRECT : la position
-- courante arrive plusieurs fois par minute et ne vaut que fraiche. Cette table,
-- elle, ne recoit QU'UN point a la cadence deja sous-echantillonnee de la piste
-- (delivery.suivi.trace-intervalle, defaut 30 s), ecrit au fil de la course.
-- « Complet » y veut dire : tout ce que le systeme RETIENT, pas chaque releve
-- brut. Le cout est donc celui d'une ligne toutes les ~30 s par mission active.
--
-- ON DELETE CASCADE
-- -----------------
-- Si une livraison disparait, sa piste n'a plus d'objet. A l'effacement RGPD, la
-- livraison est ANONYMISEE (pas supprimee) : la cascade ne se declenche donc pas,
-- et la piste — qui est une donnee personnelle (ou va le livreur, ou habite
-- l'acheteur) — est retiree EXPLICITEMENT (voir TraceLivraisonRepository.supprimerPour).
CREATE TABLE delivery_trace (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    delivery_id  UUID NOT NULL REFERENCES delivery (id) ON DELETE CASCADE,
    latitude     DOUBLE PRECISION NOT NULL,
    longitude    DOUBLE PRECISION NOT NULL,
    releve_le    TIMESTAMP NOT NULL,
    created_at   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Lecture type : tous les points d'une mission, du plus ancien au plus recent.
CREATE INDEX delivery_trace_par_mission ON delivery_trace (delivery_id, releve_le);
