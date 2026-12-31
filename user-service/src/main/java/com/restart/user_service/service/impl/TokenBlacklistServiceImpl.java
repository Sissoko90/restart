package com.restart.user_service.service.impl;

import com.restart.user_service.service.TokenBlacklistService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;

/**
 * Implémentation réactive du service de gestion de la blacklist des tokens
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TokenBlacklistServiceImpl implements TokenBlacklistService {
    
    private final ReactiveRedisTemplate<String, Object> reactiveRedisTemplate;

    private static final String REVOKED_TOKEN_PREFIX = "revoked:token:";
    private static final String REVOKED_USER_PREFIX = "revoked:user:";

    /**
     * Borne la vérification de révocation sur le chemin d'authentification.
     *
     * <p>Ces deux lectures ({@code isTokenRevoked}, {@code hasRevokedTokens})
     * s'exécutent à CHAQUE requête authentifiée. Sans borne, un Redis lent ou
     * injoignable ne renvoyait jamais : la requête restait suspendue, les
     * connexions s'accumulaient et toute la surface du service se figeait (déni
     * de service observé au pentest, 2026-12-31). On borne donc l'appel ; son
     * expiration retombe sur le repli ci-dessous.
     */
    private static final Duration REDIS_TIMEOUT = Duration.ofSeconds(1);
    
    @Override
    public Mono<Void> revokeToken(String tokenId, Duration ttl) {
        log.info("Revoking token: {}", tokenId);
        String key = REVOKED_TOKEN_PREFIX + tokenId;
        return reactiveRedisTemplate.opsForValue()
            .set(key, "revoked", ttl)
            .doOnSuccess(v -> log.info("Token revoked successfully: {}", tokenId))
            .then();
    }
    
    @Override
    public Mono<Boolean> isTokenRevoked(String tokenId) {
        String key = REVOKED_TOKEN_PREFIX + tokenId;
        return reactiveRedisTemplate.hasKey(key)
            .timeout(REDIS_TIMEOUT)
            .onErrorResume(e -> {
                // Repli fail-OPEN (false = non révoqué), ALIGNÉ sur la convention
                // du dépôt : auth-service (onErrorReturn(false)) et la passerelle
                // (defaultIfEmpty(false), « ouverture en cas de panne assumée »)
                // ouvrent sur panne Redis pour préserver la disponibilité, le
                // risque restant borné par le TTL court du jeton d'accès et par
                // le double contrôle de révocation à la passerelle. Le gain ici
                // est le timeout : échec RAPIDE au lieu d'une suspension qui
                // figeait tout le service.
                log.warn("Vérification de révocation de jeton indisponible (Redis) — ouverture best-effort : {}",
                    e.toString());
                return Mono.just(false);
            });
    }
    
    @Override
    public Mono<Void> revokeAllUserTokens(String userId) {
        log.info("Revoking all tokens for user: {}", userId);
        String key = REVOKED_USER_PREFIX + userId;
        return reactiveRedisTemplate.opsForValue()
            .set(key, "revoked", Duration.ofDays(30))
            .doOnSuccess(v -> log.info("All tokens revoked for user: {}", userId))
            .then();
    }
    
    @Override
    public Mono<Boolean> hasRevokedTokens(String userId) {
        String key = REVOKED_USER_PREFIX + userId;
        return reactiveRedisTemplate.hasKey(key)
            .timeout(REDIS_TIMEOUT)
            .onErrorResume(e -> {
                // Fail-OPEN borné, voir isTokenRevoked (convention du dépôt +
                // TTL court + double contrôle passerelle). Le fix est le timeout :
                // plus de suspension sur Redis lent/injoignable.
                log.warn("Vérification de révocation utilisateur indisponible (Redis) — ouverture best-effort : {}",
                    e.toString());
                return Mono.just(false);
            });
    }
}
