-- ============================================================================
-- Un e-mail de CONTACT pour la boutique
--
-- Complement du telephone (deja present) : une boutique peut desormais publier
-- une adresse e-mail de contact. C'est une coordonnee PUBLIQUE, au meme titre
-- que le telephone — elle figure dans la vitrine. Nullable : aucune boutique
-- existante n'en a, et le champ reste facultatif a la creation.
--
-- Longueur alignee sur la contrainte @Size(max = 160) du DTO et sur le format
-- e-mail usuel. Efface a l'anonymisation RGPD, comme le telephone (voir
-- MarketErasureService).
-- ============================================================================

ALTER TABLE boutique ADD COLUMN email VARCHAR(160);
