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

    /**
     * Révoque le jeton présenté s'il existe, SANS erreur s'il est inconnu ou vide.
     *
     * <h3>Pourquoi une variante qui ne lève pas</h3>
     *
     * {@link #revokeToken} lève {@code TOKEN_INVALID} sur un jeton absent, ce qui
     * a du sens au rafraîchissement (le client doit le savoir). À la DÉCONNEXION,
     * non : elle réussit de toute façon, et surtout cette méthode partage la
     * transaction de {@code logout}. Une erreur, même rattrapée en aval, marque
     * cette transaction en {@code rollback-only} — et annulerait la révocation de
     * la famille de l'appareil faite juste avant. Un jeton déjà révoqué (double
     * déconnexion, jeton tourné) ne doit donc pas lever ici.
     *
     * <p>{@code default} no-op : les doublures de test l'héritent sans rien faire.
     */
    default Mono<Void> revoquerJetonSiPresent(String token) {
        return Mono.empty();
    }

    /**
     * Révoque TOUTES les sessions actives d'un appareil pour un compte, et rend
     * le nombre coupé.
     *
     * <h3>Pourquoi la FAMILLE de l'appareil, et pas le seul jeton présenté</h3>
     *
     * À la déconnexion, le client envoie UN jeton de rafraîchissement. Révoquer
     * ce seul jeton laisse vivre toute autre session du même appareil — un
     * renouvellement en vol qui a tourné le jeton, une session restée ouverte
     * d'une déconnexion précédente incomplète. Elles survivraient jusqu'à leur
     * échéance (sept jours), ouvrant un accès que la personne croit fermé.
     * Fermer par {@code (userId, deviceId)} coupe la session « quoi qu'il
     * arrive », indépendamment du jeton exact que le client a sous la main.
     *
     * <p>Sans {@code deviceId} fiable (ancien client, OAuth2, biométrie), rend
     * {@code 0} sans rien toucher : on n'a rien pour reconnaître l'appareil.
     *
     * <p>{@code default} qui rend {@code 0}, comme {@link #appareilDejaVu} : les
     * doublures de test l'héritent sans rien révoquer ; l'implémentation réelle
     * ferme la famille de l'appareil.
     */
    default Mono<Long> revoquerSessionsDeLAppareil(String userId, String deviceId) {
        return Mono.just(0L);
    }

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
