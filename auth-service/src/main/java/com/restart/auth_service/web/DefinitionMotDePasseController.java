package com.abdatytch.auth_service.web;

import com.abdatytch.auth_service.constants.AppConstants;
import com.abdatytch.auth_service.constants.ErrorCode;
import com.abdatytch.auth_service.dto.request.DefinirMotDePasseRequest;
import com.abdatytch.auth_service.entities.User;
import com.abdatytch.auth_service.event.UserCreatedEvent;
import com.abdatytch.auth_service.exception.AuthException;
import com.abdatytch.auth_service.repository.UserRepository;
import com.abdatytch.auth_service.service.IEventPublisher;
import com.abdatytch.auth_service.service.IMotDePasseService;
import com.abdatytch.auth_service.service.securite.JetonDefinitionMotDePasseRedis;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * La page « je définis mon mot de passe » au bout du lien d'invitation.
 *
 * <h2>Public, et c'est le point — comme {@code /auth/security/not-me}</h2>
 *
 * La personne qui suit ce lien n'a PAS de compte actionnable : elle vient
 * justement d'en recevoir un, provisionné par un administrateur sans mot de
 * passe. Exiger un jeton d'accès serait impossible par construction. Le secret
 * est le {@code token} du corps — à usage unique, à vie courte, consommé ici une
 * seule fois par {@link JetonDefinitionMotDePasseRedis}.
 *
 * <h2>Ce que faire aboutir ce formulaire PROUVE</h2>
 *
 * Posséder le lien, c'est contrôler le canal par lequel il est parti (courriel
 * ou SMS). Définir le mot de passe VÉRIFIE donc le contact correspondant du même
 * geste — {@code EMAIL → isEmailVerified}, {@code SMS → isPhoneVerified} — et
 * rend le compte actif. Rien d'autre n'est touché : l'autre contact, s'il
 * existe, reste à vérifier par son propre parcours.
 *
 * <h2>Réponse neutre</h2>
 *
 * Un jeton absent, inconnu, expiré, déjà consommé — ou dont le compte n'existe
 * plus — rend le MÊME refus ({@code INVALID_REQUEST}), sans rien apprendre à qui
 * tâtonne. Le succès est un 200 sobre.
 */
@Slf4j
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class DefinitionMotDePasseController {

    private final JetonDefinitionMotDePasseRedis jetonDefinitionMotDePasse;
    private final IMotDePasseService motDePasseService;
    private final UserRepository userRepository;

    /**
     * Publie {@code user.created} à la COMPLÉTION de l'invitation.
     *
     * <p>La création du compte en mode invitation ne publie PAS cet événement
     * (le compte peut encore être supprimé si le lien expire). C'est ici, quand
     * la personne définit son mot de passe, que le compte devient réel : on
     * publie alors {@code user.created} pour que user-service provisionne enfin
     * son profil applicatif — plus aucun risque de profil orphelin, le compte ne
     * sera plus jamais balayé.
     */
    private final IEventPublisher eventPublisher;

    @PostMapping("/definir-mot-de-passe")
    public Mono<ResponseEntity<Map<String, String>>> definirMotDePasse(
            @Valid @RequestBody DefinirMotDePasseRequest requete) {
        log.info("Définition de mot de passe par lien d'invitation reçue");

        return jetonDefinitionMotDePasse.consommer(requete.getToken())
                .flatMap(charge -> userRepository.findById(charge.userId())
                        // Compte introuvable : même refus neutre qu'un jeton invalide.
                        .switchIfEmpty(Mono.error(new AuthException(ErrorCode.INVALID_REQUEST)))
                        // Le hachage passe par IMotDePasseService (boundedElastic) :
                        // jamais de BCrypt sur l'EventLoop.
                        .flatMap(user -> motDePasseService.chiffrer(requete.getNouveauMotDePasse())
                                .flatMap(empreinte -> userRepository.save(
                                        appliquer(user, empreinte, charge.canal())))
                                // Le compte devient RÉEL : on publie user.created,
                                // que la création en mode invitation avait différé.
                                .flatMap(sauvegarde -> publierUtilisateurCree(sauvegarde)
                                        .thenReturn(sauvegarde))))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "message", "Mot de passe défini. Vous pouvez vous connecter.")));
    }

    /**
     * Publie {@code user.created}, en best-effort. Miroir de
     * {@code AuthServiceImpl.publishUserCreatedEvent} : la publication Kafka est
     * portée sur boundedElastic (jamais sur l'EventLoop), et une panne de bus est
     * journalisée sans faire échouer la définition du mot de passe — le mot de
     * passe est déjà enregistré, le compte est actif.
     */
    private Mono<Void> publierUtilisateurCree(User user) {
        return Mono.fromRunnable(() -> eventPublisher.publishUserCreated(
                        UserCreatedEvent.builder()
                                .authUserId(user.getId())
                                .email(user.getEmail())
                                .phoneNumber(user.getPhoneNumber())
                                .firstName(user.getFirstName())
                                .lastName(user.getLastName())
                                .role(user.getRole())
                                .createdAt(LocalDateTime.now())
                                .build()))
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(ignore -> log.info(
                        "Événement UserCreated publié (invitation complétée) pour: {}", user.getId()))
                .onErrorResume(erreur -> {
                    log.error("Publication de l'événement UserCreated échouée pour {} : {}",
                            user.getId(), erreur.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then();
    }

    /**
     * Pose l'empreinte, vérifie le contact du canal, active le compte.
     *
     * <p>Seul le contact du CANAL par lequel le lien est parti est marqué
     * vérifié : avoir reçu le lien par courriel ne prouve rien sur le numéro, et
     * inversement.
     */
    private static User appliquer(User user, String empreinte, String canal) {
        user.setPasswordHash(empreinte);
        if (AppConstants.CANAL_SMS.equals(canal)) {
            user.setIsPhoneVerified(true);
        } else {
            user.setIsEmailVerified(true);
        }
        user.setIsActive(true);
        // L'INVITATION EST HONORÉE : on efface le marqueur de suppression. Le
        // compte à invitation_expires_at = NULL est désormais hors de portée du
        // planificateur — plus jamais supprimable par le balayage.
        user.setInvitationExpiresAt(null);
        return user;
    }
}
