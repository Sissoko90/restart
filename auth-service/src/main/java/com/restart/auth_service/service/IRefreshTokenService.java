package com.restart.auth_service.service;

import com.restart.auth_service.entities.RefreshToken;
import com.restart.auth_service.entities.User;
import reactor.core.publisher.Mono;

/**
 * Gestion des refresh tokens.
 */
public interface IRefreshTokenService {

    /**
     * Ouvre une session (refresh token) pour {@code user}.
     *
     * @param accessJti le {@code jti} du jeton d'accès émis en même temps, stocké
     *        sur la session pour pouvoir révoquer ce jeton précis à la fermeture.
     *        {@code null} accepté (flux qui n'en fournit pas) : la fermeture se
     *        rabat alors sur la seule révocation du refresh token.
     */
    Mono<RefreshToken> createRefreshToken(User user, String ipAddress, String userAgent,
                                          String accessJti);

    /**
     * Variante sans {@code jti} : la session est ouverte sans lien vers son
     * jeton d'accès. Conservée pour les appelants qui ne le fournissent pas.
     */
    default Mono<RefreshToken> createRefreshToken(User user, String ipAddress, String userAgent) {
        return createRefreshToken(user, ipAddress, userAgent, null);
    }

    /**
     * Réécrit le {@code jti} du jeton d'accès d'une session, après un
     * rafraîchissement (nouveau jeton d'accès = nouveau {@code jti}).
     *
     * <p>Sans cela, fermer une session après un rafraîchissement révoquerait le
     * jeton d'accès remplacé, et celui en cours survivrait — l'expulsion ne
     * serait pas immédiate.
     *
     * <p>{@code default} no-op : l'implémentation réelle le surcharge. Les
     * doublures de test qui n'exercent pas ce chemin l'héritent sans rien faire.
     */
    default Mono<Void> majAccessJti(RefreshToken session, String accessJti) {
        return Mono.empty();
    }

    /**
     * Retourne le token s'il existe, n'est pas révoqué et n'est pas expiré.
     * Émet une {@code AuthException} sinon.
     */
    Mono<RefreshToken> validateAndGetRefreshToken(String token);

    Mono<Void> revokeToken(String token);

    Mono<Void> revokeAllUserTokens(User user);

    /**
     * Révoque TOUTES les sessions actives de la plateforme (réponse à une fuite
     * de base). Opération d'administration de masse, réservée au SUPER_ADMIN.
     * Rend le nombre de sessions coupées.
     */
    Mono<Long> revoquerToutesLesSessions();

    Mono<Void> cleanupExpiredTokens();

    /**
     * Cet appareil ({@code X-Device-Id}) a-t-il DÉJÀ ouvert une session pour ce
     * compte ? Sert à n'alerter « nouvel appareil » que sur un appareil jamais vu.
     *
     * <p>{@code default} prudent qui rend {@code true} (appareil « connu », donc
     * pas d'alerte) : les doublures de test l'héritent sans fausse alerte, et un
     * {@code deviceId} absent ne déclenche rien non plus. L'implémentation réelle
     * interroge l'historique des sessions.
     */
    default Mono<Boolean> appareilDejaVu(String userId, String deviceId) {
        return Mono.just(true);
    }
}
