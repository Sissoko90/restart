package com.restart.auth_service.service.impl;

import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.constants.WebConstants;
import com.restart.auth_service.dto.response.UserResponse;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.mappers.UserMapper;
import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.service.IAccountErasureService;
import com.restart.auth_service.service.IInternalAccountService;
import com.restart.auth_service.service.ISessionService;
import com.restart.commons.erasure.UserErasureRequestedEvent.ErasureReason;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Operations de {@code /internal/auth/**}.
 *
 * <p>Voir {@link IInternalAccountService} pour le pourquoi de ce service.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InternalAccountServiceImpl implements IInternalAccountService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final IAccountErasureService accountErasureService;
    private final ISessionService sessionService;

    @Override
    @Transactional(readOnly = true)
    public Mono<UserResponse> lireCompte(String userId) {
        log.info(WebConstants.LOG_INFO_INTERNAL_GET_USER, userId);

        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .map(userMapper::toResponse)
                .doOnSuccess(reponse -> log.info(
                        WebConstants.LOG_INFO_INTERNAL_USER_RETRIEVED, userId));
    }

    @Override
    @Transactional
    public Mono<Void> definirActif(String userId, boolean actif) {
        log.info("Compte {} : mise à actif={} (bannissement/réactivation)", userId, actif);
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .flatMap(user -> {
                    user.setIsActive(actif);
                    return userRepository.save(user);
                })
                // Désactivation : on FERME toutes les sessions (jeton d'accès vivant
                // + refresh). Le refus au login/refresh ne suffit pas tant qu'un
                // jeton d'accès de 15 min n'a pas expiré. La réactivation ne rouvre
                // aucune session : la personne se reconnecte normalement.
                .flatMap(user -> actif
                        ? Mono.empty()
                        : sessionService.fermerToutes(userId, false, null))
                .then();
    }

    @Override
    @Transactional
    public Mono<UUID> effacerCompte(String userId, String demandeur) {
        log.info(WebConstants.LOG_INFO_INTERNAL_DELETE_USER, userId);

        // L'existence est verifiee d'abord : requestErasure tolere un sujet
        // inconnu (il compte zero enregistrement), or le contrat de cet endpoint
        // est de signaler un identifiant inexistant a l'appelant.
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.defer(() -> {
                    log.error(WebConstants.LOG_ERROR_REQUEST_FAILED, userId);
                    return Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND));
                }))
                .flatMap(user -> accountErasureService.requestErasure(
                        userId, demandeur, ErasureReason.DEMANDE_DE_LA_PERSONNE))
                // Un effacement qui ne rend aucun identifiant de demande n'a pas
                // ete enregistre au registre. Sans ce garde-fou, le `thenReturn`
                // de l'appelant emet 204 sur un Mono vide : l'appelant considere
                // la personne effacee, et personne ne reprend le traitement.
                // C'est le pire des etats pour une operation dont la preuve est
                // exigee par l'article 5.2.
                .switchIfEmpty(Mono.error(new IllegalStateException(
                        WebConstants.EX_EFFACEMENT_NON_ENREGISTRE + userId)))
                .doOnSuccess(requestId -> log.info(
                        WebConstants.LOG_INFO_EFFACEMENT_ENREGISTRE, userId, requestId));
    }
}
