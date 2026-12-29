package com.restart.commons.session;

import java.time.Instant;

/**
 * Une session liée à un appareil vient d'être révoquée.
 *
 * <h2>Pourquoi un événement, et pourquoi il porte le {@code deviceId}</h2>
 *
 * Le jeton push (FCM) d'un appareil vit dans notification-service, pas dans
 * auth-service. À la déconnexion volontaire, le client retire lui-même son
 * jeton (l'appel est encore authentifié). Mais une révocation SUBIE — bannissement
 * administratif, « ce n'était pas moi », expulsion à distance — part du serveur,
 * et le client ne peut plus rien retirer : son jeton push resterait enregistré,
 * et le compte continuerait de recevoir ses notifications sur un appareil dont
 * il a été sorti. Sur un appareil partagé, c'est une fuite.
 *
 * <p>L'événement porte donc le couple {@code (userId, deviceId)} : c'est la
 * SEULE clé qui permet à notification-service de ne retirer que le jeton de CET
 * appareil, sans toucher aux autres appareils de la personne (son téléphone,
 * par exemple, qu'elle veut garder joignable).
 *
 * <p>Asynchrone et best-effort du côté producteur : une déconnexion réussit
 * même si la publication échoue. La session est déjà révoquée côté auth ; la
 * purge push est un nettoyage, pas une condition de la déconnexion.
 *
 * @param userId    le porteur ({@code sub} des jetons)
 * @param deviceId  l'identifiant stable de l'appareil (en-tête {@code X-Device-Id})
 * @param reason    motif de la révocation
 * @param revokedAt horodatage de la révocation
 */
public record SessionRevokedEvent(
        String userId,
        String deviceId,
        Reason reason,
        Instant revokedAt
) {

    public static SessionRevokedEvent of(String userId, String deviceId, Reason reason) {
        return new SessionRevokedEvent(userId, deviceId, reason, Instant.now());
    }

    public enum Reason {
        /** Déconnexion volontaire depuis l'appareil. */
        LOGOUT,
        /** Expulsion à distance, décision de sécurité ou administrative. */
        REVOCATION_DISTANTE
    }
}
