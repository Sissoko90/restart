-- `variables` etait JSONB, mais l'entite R2DBC la porte en String (le pilote
-- PostgreSQL ne convertit pas une String en jsonb sans codec dedie). L'INSERT
-- echouait donc avec « column variables is of type jsonb but expression is of
-- type character varying » -- des la PREMIERE demande REELLEMENT produite sur
-- `notification.demandee` (le pipeline etait dormant, sans producteur : le
-- defaut n'avait jamais ete exerce).
--
-- Rien n'interroge `variables` avec un operateur jsonb : elle est ECRITE comme
-- une chaine JSON (`Notification.variables` est un String) et LUE puis parsee
-- par Jackson. Le type jsonb n'apportait donc rien. On passe en TEXT, que le
-- pilote lie directement depuis un String.
ALTER TABLE notification ALTER COLUMN variables DROP DEFAULT;
ALTER TABLE notification ALTER COLUMN variables TYPE text USING variables::text;
ALTER TABLE notification ALTER COLUMN variables SET DEFAULT '{}';
