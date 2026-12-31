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
                // Repli fail-CLOSED (true = traité comme révoqué -> refus), aligné
                // sur la posture de révocation d'IDENTITÉ de la passerelle :
                // TokenRevocationChecker a `gateway.revocation.fail-open` à FALSE
                // par défaut (une panne Redis refuse le jeton). Ne pas POUVOIR
                // prouver qu'un jeton n'est pas révoqué ne doit pas le laisser
                // passer : on refuse. Le gain du timeout est le refus RAPIDE au
                // lieu d'une suspension qui figeait le service.
                // (NB : le fail-open d'IpBlacklistWebFilter vise la liste noire
                // d'IP, un autre compromis ; ne pas le confondre avec l'identité.)
                log.error("Vérification de révocation de jeton indisponible (Redis) — refus fail-closed : {}",
                    e.toString());
                return Mono.just(true);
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
                // Fail-CLOSED borné, voir isTokenRevoked : panne Redis => on
                // considère qu'une révocation PEUT exister (refus rapide), jamais
                // un hang ni un contournement.
                log.error("Vérification de révocation utilisateur indisponible (Redis) — refus fail-closed : {}",
                    e.toString());
                return Mono.just(true);
            });
    }
}
