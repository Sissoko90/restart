package com.restart.auth_service.service.impl;

import com.restart.auth_service.constants.AppConstants;
import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.constants.ServiceConstants;
import com.restart.auth_service.entities.RefreshToken;
import com.restart.auth_service.entities.User;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.repository.RefreshTokenRepository;
import com.restart.auth_service.event.SessionEventPublisher;
import com.restart.auth_service.service.IRefreshTokenService;
import com.restart.commons.security.EmpreinteDeSecret;
import com.restart.commons.security.SecretMasking;
import com.restart.commons.session.SessionRevokedEvent;
import com.restart.auth_service.config.ParametresDeSession;
import com.restart.auth_service.util.ReactiveRequestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Comparator;

/**
 * Gestion réactive des refresh tokens.
 *
 * <p>R2DBC ne gère pas les relations : le token porte désormais {@code userId}
 * et non plus l'entité {@code User}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshTokenServiceImpl implements IRefreshTokenService {

    private final RefreshTokenRepository refreshTokenRepository;

    private final ParametresDeSession parametresDeSession;

    /**
     * Avertit notification-service des appareils révoqués, pour qu'il cesse d'y
     * pousser. Best-effort (voir {@link SessionEventPublisher}) : son échec ne
     * fait jamais échouer une révocation.
     */
    private final SessionEventPublisher sessionEventPublisher;

    @Override
    @Transactional
    public Mono<RefreshToken> createRefreshToken(User user, String ipAddress, String userAgent,
                                                 String accessJti) {
        log.info(ServiceConstants.LOG_INFO_CREATING_REFRESH_TOKEN, user.getId());

        // L'identifiant d'appareil voyage par le CONTEXTE Reactor (pose par le
        // controleur depuis l'en-tete X-Device-Id) : ainsi aucune signature de la
        // chaine de connexion n'a eu a changer pour le transporter jusqu'ici.
        return Mono.deferContextual(contexte -> {
            String deviceId = contexte
                    .<String>getOrEmpty(ReactiveRequestUtil.CLE_CONTEXTE_DEVICE_ID)
                    .orElse(null);

            // Le secret est tire ICI et n'est jamais ecrit : seule son empreinte
            // part en base. C'est la seule occasion de le connaitre, et c'est
            // pourquoi il voyage sur le champ transitoire valeurEnClair.
            String secret = EmpreinteDeSecret.nouveauSecret();

            RefreshToken refreshToken = RefreshToken.builder()
                    .userId(user.getId())
                    .empreinte(EmpreinteDeSecret.empreinte(secret))
                    .expiresAt(LocalDateTime.now().plusDays(AppConstants.REFRESH_TOKEN_VALIDITY_DAYS))
                    .ipAddress(ipAddress)
                    .userAgent(userAgent)
                    .deviceId(deviceId)
                    .accessJti(accessJti)
                    .build();

            // 1) Une seule session par appareil : on revoque la precedente du
            //    MEME appareil. 2) Puis on fait de la place sous le plafond en
            //    evincant les plus anciennes. La nouvelle connexion ne doit
            //    jamais echouer pour ces deux motifs.
            return revoquerMemeAppareil(user.getId(), deviceId)
                    .then(evincerLesPlusAnciennes(user.getId()))
                    .then(refreshTokenRepository.save(refreshToken))
                    // Repose le secret APRES l'enregistrement. save() rend
                    // l'entite telle que la base la connait, donc sans le champ
                    // transitoire : le poser avant serait perdu, et l'appelant
                    // transmettrait un jeton vide au client.
                    .map(enregistre -> {
                        enregistre.setValeurEnClair(secret);
                        return enregistre;
                    });
        });
    }

    /**
     * Revoque les sessions ACTIVES du meme appareil pour ce compte, avant d'en
     * creer une nouvelle : une connexion sur un appareil deja connecte remplace
     * sa session au lieu d'en empiler une seconde.
     *
     * <p>Sans identifiant d'appareil (ancien client, OAuth2, biometrie), on ne
     * deduplique pas — on n'a rien de fiable pour reconnaitre l'appareil.
     */
    private Mono<Void> revoquerMemeAppareil(String userId, String deviceId) {
        // Même geste que la déconnexion par appareil : on partage le code, pour
        // qu'une correction (un filtre, un index) profite aux deux chemins.
        return revoquerSessionsDeLAppareil(userId, deviceId).then();
    }

    @Override
    @Transactional
    public Mono<Long> revoquerSessionsDeLAppareil(String userId, String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            // Rien de fiable pour reconnaître l'appareil : on ne révoque rien
            // plutôt que de couper des sessions au hasard.
            return Mono.just(0L);
        }
        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(userId)
                .filter(jeton -> deviceId.equals(jeton.getDeviceId()) && !jeton.isExpired())
                .flatMap(this::revoquerSession)
                .count();
    }

    /**
     * Révoque les sessions LES PLUS ANCIENNES pour que, la nouvelle comprise, le
     * compte reste sous son plafond ({@link ParametresDeSession#maxParCompte()}).
     *
     * <p>Fenêtre glissante, et c'est un choix : une connexion sur un nouvel
     * appareil REUSSIT toujours, et c'est la session la plus ancienne qui cede —
     * jamais un refus qui enfermerait dehors quelqu'un dont de vieilles sessions
     * trainent. Un plafond {@code <= 0} desactive la regle.
     *
     * <p>On ne compte que les sessions VALIDES (ni revoquees — deja exclues par
     * la requete — ni expirees) : une session expiree n'occupe pas une place.
     */
    private Mono<Void> evincerLesPlusAnciennes(String userId) {
        int max = parametresDeSession.maxParCompte();
        if (max <= 0) {
            return Mono.empty();
        }
        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(userId)
                .filter(jeton -> !jeton.isExpired())
                .collectSortedList(Comparator.comparing(
                        RefreshToken::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .flatMap(actives -> {
                    // On laisse la place pour la nouvelle : au plus (max - 1)
                    // anciennes survivent.
                    int aEvincer = actives.size() - (max - 1);
                    if (aEvincer <= 0) {
                        return Mono.empty();
                    }
                    log.info("Plafond de sessions atteint pour {} : eviction de {} session(s) ancienne(s)",
                            userId, aEvincer);
                    return Flux.fromIterable(actives.subList(0, aEvincer))
                            .flatMap(this::revoquerSession)
                            .then();
                });
    }

    private Mono<RefreshToken> revoquerSession(RefreshToken jeton) {
        jeton.setIsRevoked(true);
        jeton.setRevokedAt(LocalDateTime.now());
        return refreshTokenRepository.save(jeton);
    }

    @Override
    public Mono<Boolean> appareilDejaVu(String userId, String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            // Sans identifiant d'appareil, aucune comparaison fiable : on ne
            // prétend pas découvrir un « nouvel appareil ».
            return Mono.just(true);
        }
        // TOUT l'historique (revoquees comprises) : un appareil déjà vu dont la
        // session a expiré ne doit pas redéclencher l'alerte « nouvel appareil ».
        return refreshTokenRepository.findByUserId(userId)
                .any(jeton -> deviceId.equals(jeton.getDeviceId()));
    }

    @Transactional
    @Override
    public Mono<Void> majAccessJti(RefreshToken session, String accessJti) {
        if (session == null || accessJti == null || accessJti.isBlank()) {
            return Mono.empty();
        }
        session.setAccessJti(accessJti);
        return refreshTokenRepository.save(session).then();
    }

    @Transactional
    @Override
    public Mono<RefreshToken> validateAndGetRefreshToken(String token) {
        // Une EMPREINTE, jamais le jeton. Un jeton de rafraichissement dans les
        // journaux permet de renouveler une session indefiniment : c'est un
        // justificatif de longue duree, pas un identifiant.
        log.info(ServiceConstants.LOG_INFO_VALIDATING_REFRESH_TOKEN,
                SecretMasking.masquer(token));

        if (estVide(token)) {
            // EmpreinteDeSecret.empreinte leve sur une valeur vide, et cette
            // levee traverserait la chaine en 500. Or le jeton vient de
            // l'appelant : une requete sans jeton doit se REFUSER, pas produire
            // une erreur serveur. findByToken(null) rendait un Mono vide, donc
            // un TOKEN_INVALID ; le comportement est conserve ici explicitement.
            return Mono.error(new AuthException(ErrorCode.TOKEN_INVALID));
        }

        // La base ne porte que l'empreinte : c'est elle qu'on cherche, pas le
        // jeton presente. Une recherche par jeton ne rendrait plus jamais rien,
        // et chaque rafraichissement echouerait en TOKEN_INVALID.
        return refreshTokenRepository.findByEmpreinte(EmpreinteDeSecret.empreinte(token))
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.TOKEN_INVALID)))
                .flatMap(refreshToken -> {
                    // Distinguer révocation et expiration : le client doit savoir
                    // s'il peut se réauthentifier ou si le token a été invalidé.
                    if (Boolean.TRUE.equals(refreshToken.getIsRevoked())) {
                        log.warn(ServiceConstants.LOG_WARN_REFRESH_TOKEN_REVOKED,
                                SecretMasking.masquer(token));
                        return Mono.error(new AuthException(ErrorCode.TOKEN_INVALID));
                    }
                    if (refreshToken.isExpired()) {
                        // Ces deux branches utilisaient « Tentative de renvoi trop
                        // rapide pour: {} », qui ne decrit ni l'un ni l'autre. Le
                        // message faux est la raison pour laquelle la fuite est
                        // passee inaperçue.
                        log.warn(ServiceConstants.LOG_WARN_REFRESH_TOKEN_EXPIRED,
                                SecretMasking.masquer(token));
                        return Mono.error(new AuthException(ErrorCode.REFRESH_TOKEN_EXPIRED));
                    }
                    return Mono.just(refreshToken);
                });
    }

    @Override
    @Transactional
    public Mono<Void> revokeToken(String token) {
        log.info(ServiceConstants.LOG_INFO_REVOKING_REFRESH_TOKEN,
                SecretMasking.masquer(token));

        if (estVide(token)) {
            return Mono.error(new AuthException(ErrorCode.TOKEN_INVALID));
        }

        return refreshTokenRepository.findByEmpreinte(EmpreinteDeSecret.empreinte(token))
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.TOKEN_INVALID)))
                .flatMap(refreshToken -> {
                    refreshToken.setIsRevoked(true);
                    refreshToken.setRevokedAt(LocalDateTime.now());
                    return refreshTokenRepository.save(refreshToken);
                })
                .then();
    }

    @Override
    @Transactional
    public Mono<Void> revoquerJetonSiPresent(String token) {
        if (estVide(token)) {
            // À la déconnexion, un client sans jeton n'est pas une erreur.
            return Mono.empty();
        }
        // Pas de switchIfEmpty(error), à la différence de revokeToken : un jeton
        // inconnu COMPLÈTE vide, pour ne pas marquer la transaction de logout en
        // rollback-only et annuler la révocation de la famille déjà faite.
        return refreshTokenRepository.findByEmpreinte(EmpreinteDeSecret.empreinte(token))
                .flatMap(refreshToken -> {
                    refreshToken.setIsRevoked(true);
                    refreshToken.setRevokedAt(LocalDateTime.now());
                    return refreshTokenRepository.save(refreshToken);
                })
                .then();
    }

    /**
     * Jeton absent ou blanc.
     *
     * <p>Teste avant tout calcul d'empreinte : {@code empreinte("")} leve, et
     * cette levee deviendrait un 500 sur une entree entierement controlee par
     * l'appelant.
     */
    private static boolean estVide(String token) {
        return token == null || token.isBlank();
    }

    @Override
    @Transactional
    public Mono<Void> revokeAllUserTokens(User user) {
        log.info(ServiceConstants.LOG_INFO_REVOKING_REFRESH_TOKEN, user.getId());

        return refreshTokenRepository.findByUserIdAndIsRevokedFalse(user.getId())
                .doOnNext(token -> {
                    token.setIsRevoked(true);
                    token.setRevokedAt(LocalDateTime.now());
                })
                .flatMap(refreshTokenRepository::save)
                // Toute session serveur fermée déconnecte l'appareil : on prévient
                // notification-service pour chaque appareil DISTINCT touché, afin
                // qu'il cesse d'y pousser (verrouillage « ce n'était pas moi »,
                // bannissement via lockAccount, changement de rôle, reset du mot de
                // passe passent tous par ici). Le retrait aval est idempotent et le
                // client ré-enregistre son jeton push à sa prochaine connexion, donc
                // prévenir même pour une révocation « bénigne » ne coûte rien.
                // Filtrer AVANT de projeter : Reactor interdit un null dans le
                // flux, et une session sans appareil (ancien client) en produirait.
                .filter(token -> token.getDeviceId() != null && !token.getDeviceId().isBlank())
                .map(RefreshToken::getDeviceId)
                .distinct()
                .flatMap(deviceId -> sessionEventPublisher.publishRevoked(
                        SessionRevokedEvent.of(user.getId(), deviceId,
                                SessionRevokedEvent.Reason.REVOCATION_DISTANTE)))
                .then();
    }

    @Override
    public Mono<Long> revoquerToutesLesSessions() {
        log.warn("Révocation de TOUTES les sessions actives (réponse à une fuite de base)");
        return refreshTokenRepository.revoquerToutesLesSessionsActives(LocalDateTime.now());
    }

    @Override
    @Transactional
    public Mono<Void> cleanupExpiredTokens() {
        log.info(ServiceConstants.LOG_INFO_RESENDING_CODE, "system");
        return refreshTokenRepository.deleteByExpiresAtBefore(LocalDateTime.now());
    }
}
