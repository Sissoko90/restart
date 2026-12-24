-- ============================================================================
-- order-service V9 — purge des PII dans les payloads d'outbox DÉJÀ envoyés
-- ============================================================================
-- Depuis cette version, CommandeOutboxRepository.marquerEnvoye VIDE le payload
-- dès l'accusé du courtier (le payload n'est qu'une enveloppe de transport, qui
-- porte des PII de destination : destinataire, téléphone, adresse). Mais les
-- lignes envoyées AVANT ce changement — dans les bases de dev qui avaient déjà
-- joué V8 — gardent encore leur payload. On les purge ici, une fois.
--
-- La table commande_outbox est NÉE en V8 (même lot) : en production elle n'a
-- jamais été peuplée, donc cette migration n'y touche rien. Elle n'existe que
-- pour les environnements de développement où des lignes envoyées traînent.
-- ============================================================================

UPDATE commande_outbox
   SET payload = ''
 WHERE envoye = TRUE
   AND payload <> '';
