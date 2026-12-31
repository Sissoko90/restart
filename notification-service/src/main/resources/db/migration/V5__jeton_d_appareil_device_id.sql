-- ==========================================================
-- notification-service : identifiant d'appareil sur les jetons push
-- ==========================================================
-- Jusqu'ici un jeton push n'etait rattache qu'a une PERSONNE
-- (destinataire_id). A la revocation d'une session, auth-service sait fermer
-- l'acces d'un APPAREIL precis (en-tete X-Device-Id), mais ne pouvait pas dire
-- a ce service quel jeton push couper : rien ne reliait un jeton FCM a un
-- appareil.
--
-- Consequence, sur une revocation SUBIE (bannissement, « ce n'etait pas moi »,
-- expulsion a distance) : le client ne peut plus retirer son jeton lui-meme
-- (sa session est coupee), et le compte continuait de recevoir ses
-- notifications sur un appareil dont il est sorti. Sur un appareil partage,
-- une fuite — alerte de securite, montant de commande.
--
-- On ajoute donc l'identifiant d'appareil, renseigne a l'enregistrement depuis
-- l'en-tete que le client envoie deja sur chaque requete. Il permet de ne
-- retirer QUE le jeton de l'appareil revoque, sans toucher aux autres
-- appareils de la personne.
-- ==========================================================

-- Nullable : les jetons enregistres AVANT cette migration n'ont pas
-- d'identifiant d'appareil, et un client ancien peut ne pas en envoyer. Une
-- valeur absente signifie simplement « non ciblable par appareil » — le retrait
-- par (personne, appareil) ne les concerne pas, le reste (retrait par jeton,
-- par personne, purge des dormants) continue de s'appliquer.
ALTER TABLE jeton_d_appareil
    ADD COLUMN IF NOT EXISTS device_id VARCHAR(100);

-- La requete de revocation : les jetons d'une personne SUR un appareil donne.
-- Index sur le couple, car c'est ainsi qu'on interroge — jamais par device_id
-- seul (un meme identifiant d'appareil peut servir a plusieurs personnes sur un
-- poste partage, et on ne coupe que la paire concernee).
CREATE INDEX IF NOT EXISTS idx_jeton_destinataire_appareil
    ON jeton_d_appareil (destinataire_id, device_id);
