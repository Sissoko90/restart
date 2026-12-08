package com.abdatytch.auth_service.web;

import com.abdatytch.auth_service.config.ParametresDePasMoi;
import com.abdatytch.auth_service.constants.ErrorCode;
import com.abdatytch.auth_service.dto.request.PasMoiRequest;
import com.abdatytch.auth_service.dto.response.PasMoiResponse;
import com.abdatytch.auth_service.entities.User;
import com.abdatytch.auth_service.exception.AuthException;
import com.abdatytch.auth_service.repository.UserRepository;
import com.abdatytch.auth_service.service.IAccountLockoutService;
import com.abdatytch.auth_service.service.IAlerteDeSecuriteService;
import com.abdatytch.auth_service.service.ISessionService;
import com.abdatytch.auth_service.service.securite.JetonPasMoiRedis;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Le geste « ce n'est pas moi » d'une alerte de sécurité.
 *
 * <h2>Public, et c'est le point</h2>
 *
 * L'endpoint ne demande AUCUN jeton d'accès : la personne qui désavoue une
 * connexion ou une activation est peut-être justement dépossédée de son compte,
 * ou lit l'alerte sur un appareil où elle n'est pas connectée. Le secret, c'est
 * le jeton à usage unique du corps — fabriqué par le service d'alerte, lié à un
 * compte et à une portée, consommé ici une seule fois.
 *
 * <h2>Escalade proportionnée</h2>
 *
 * <ul>
 *   <li><b>Nouvelle connexion</b> désavouée → on révoque les sessions de
 *       l'appareil suspect (expulsion immédiate via la passerelle), sans toucher
 *       aux autres appareils ;</li>
 *   <li><b>Activation de sécurité</b> désavouée (2FA, biométrie) → quelqu'un est
 *       allé assez loin pour poser une protection : on VERROUILLE le compte
 *       entier (toutes les sessions coupées) et on exige une réinitialisation du
 *       mot de passe.</li>
 * </ul>
 *
 * <p>Dans les deux cas, un message de SUIVI part ensuite : « vos identifiants
 * sont menacés, changez-les ».
 */
@Slf4j
@RestController
@RequestMapping("/auth/security")
@RequiredArgsConstructor
public class SecuriteController {

    private final JetonPasMoiRedis jetonPasMoi;
    private final ISessionService sessionService;
    private final IAccountLockoutService accountLockoutService;
    private final IAlerteDeSecuriteService alerteDeSecuriteService;
    private final UserRepository userRepository;

    /**
     * La durée du verrou « pas moi », externalisée et rechargeable à chaud.
     *
     * <p>Un bean {@code @RefreshScope} plutôt qu'un {@code @Value} ici : la
     * valeur change par {@code SECURITE_PASMOI_VERROU_MINUTES} (config-repo) et
     * un {@code POST /actuator/refresh} l'applique sans redémarrage. Voir
     * {@link ParametresDePasMoi}.
     */
    private final ParametresDePasMoi parametresPasMoi;

    @PostMapping("/not-me")
    public Mono<ResponseEntity<PasMoiResponse>> ceNestPasMoi(
            @Valid @RequestBody PasMoiRequest requete) {
        log.info("Action « ce n'est pas moi » reçue");

        return jetonPasMoi.consommer(requete.getToken())
                .flatMap(charge -> userRepository.findById(charge.userId())
                        // Compte introuvable : même refus neutre qu'un jeton invalide.
                        .switchIfEmpty(Mono.error(new AuthException(ErrorCode.INVALID_REQUEST)))
                        .flatMap(user -> bloquer(user)
                                // Le message de suivi part APRÈS le blocage, et ne
                                // doit pas le faire échouer : il est best-effort.
                                .then(alerteDeSecuriteService.identifiantsMenaces(user))
                                .thenReturn(reponse())))
                .map(ResponseEntity::ok);
    }

    /**
     * Verrouille le compte — dans LES DEUX cas.
     *
     * <h3>Pourquoi un nouvel appareil désavoué verrouille désormais aussi</h3>
     *
     * Auparavant, « ce n'est pas moi » sur une nouvelle connexion ne révoquait
     * que la session de l'appareil suspect. Mesure du 2026-11-30 : l'intrus se
     * reconnectait aussitôt avec le même mot de passe — ce qui est logique,
     * puisqu'une connexion réussie prouve qu'il le détient. Désavouer une
     * connexion, c'est donc affirmer que les identifiants sont compromis, au
     * même titre qu'une activation de sécurité. Les deux verrouillent le compte
     * entier ({@code lockAccount} coupe toutes les sessions et révoque les
     * jetons de rafraîchissement) et exigent une réinitialisation.
     *
     * <p>La durée vient de {@link ParametresDePasMoi}, lue À CHAQUE appel pour
     * que le rechargement à chaud s'applique.
     */
    private Mono<Void> bloquer(User user) {
        // L'identifiant est le téléphone s'il existe, sinon l'adresse —
        // lockAccount résout le compte par cet identifiant.
        String identifiant = user.getPhoneNumber() != null && !user.getPhoneNumber().isBlank()
                ? user.getPhoneNumber()
                : user.getEmail();
        if (identifiant == null || identifiant.isBlank()) {
            // Ni téléphone ni adresse : on se rabat sur la coupure de toutes les
            // sessions, faute d'identifiant pour poser le verrou.
            log.warn("Verrouillage « pas moi » impossible (aucun identifiant) pour {} : "
                    + "repli sur la coupure de toutes les sessions", user.getId());
            return sessionService.fermerToutes(user.getId(), false, null).then();
        }
        return accountLockoutService.lockAccount(identifiant, parametresPasMoi.verrouMinutes());
    }

    private PasMoiResponse reponse() {
        // Les deux portées verrouillent désormais : réponse uniforme.
        return PasMoiResponse.builder()
                .verrouille(true)
                .message("Compte verrouillé pour vous protéger. "
                        + "Réinitialisez votre mot de passe pour le récupérer.")
                .build();
    }
}
