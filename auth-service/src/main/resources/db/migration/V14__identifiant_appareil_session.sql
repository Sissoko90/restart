-- Identifiant d'appareil sur une session (jeton de rafraichissement).
--
-- Permet la regle « une seule session active par appareil » : a la connexion,
-- l'appareil envoie un identifiant stable (en-tete X-Device-Id, engendre et
-- conserve cote client), et le serveur revoque la session precedente portant le
-- MEME identifiant pour ce compte avant d'en creer une nouvelle.
--
-- NULLABLE a dessein : les anciennes sessions, et les connexions sans
-- identifiant (OAuth2, biometrie, clients qui n'envoient pas l'en-tete), restent
-- valides et ne sont simplement pas dedupliquees par appareil.
ALTER TABLE refresh_tokens ADD COLUMN IF NOT EXISTS device_id VARCHAR(100);

-- Recherche des sessions actives d'un meme appareil, pour la deduplication.
CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user_device
    ON refresh_tokens (user_id, device_id)
    WHERE is_revoked = false;
