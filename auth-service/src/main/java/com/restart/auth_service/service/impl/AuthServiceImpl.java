package com.restart.auth_service.service.impl;

import com.restart.auth_service.util.IdentifiantDeCompte;
import com.restart.auth_service.util.PhoneNumbers;
import com.restart.auth_service.client.GatewayGeoLocationClient;
import com.restart.commons.security.SecretMasking;
import com.restart.auth_service.constants.AppConstants;
import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.constants.ServiceConstants;
import com.restart.auth_service.dto.request.*;
import com.restart.auth_service.dto.response.AuthResponse;
import com.restart.auth_service.dto.response.VerificationResponse;
import com.restart.auth_service.entities.User;
import com.restart.auth_service.enums.EventType;
import com.restart.auth_service.enums.Status;
import com.restart.auth_service.enums.UserRole;
import com.restart.auth_service.enums.VerificationCodeType;
import com.restart.auth_service.event.SessionEventPublisher;
import com.restart.auth_service.event.UserCreatedEvent;
import com.restart.auth_service.event.UserLoggedInEvent;
import com.restart.commons.session.SessionRevokedEvent;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.mappers.AuthResponseMapper;
import com.restart.auth_service.mappers.VerificationResponseMapper;
import com.restart.auth_service.metrics.AuthMetrics;
import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.service.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.time.LocalDateTime;
import com.restart.commons.notification.IMessagerieSortante;

/**
 * Authentification, en réactif de bout en bout.
 *
 * <p>Points d'attention de la migration depuis JPA :
 * <ul>
 *   <li>les {@code orElseThrow} deviennent des {@code switchIfEmpty(Mono.error(...))} ;</li>
 *   <li>l'ordre des contrôles métier est strictement conservé (il porte des
 *       décisions de sécurité : le mot de passe est vérifié <b>avant</b> l'OTP) ;</li>
 *   <li>la publication Kafka et la géolocalisation restent « best effort » : leur
 *       échec ne fait jamais échouer une authentification ;</li>
 *   <li>la journalisation d'un échec est chaînée <b>avant</b> la propagation de
 *       l'erreur, pour ne pas perdre la trace.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuthServiceImpl implements IAuthService {

    /** Préfixe des numéros factices pour les parcours par email seul. */
    private static final String TEMP_PHONE_PREFIX = "temp_";

    private final UserRepository userRepository;
    private final IVerificationCodeService verificationCodeService;
    private final IJwtService jwtService;
    private final IRefreshTokenService refreshTokenService;
    private final IAuthenticationLogService authenticationLogService;
    private final AuthResponseMapper authResponseMapper;
    private final VerificationResponseMapper verificationResponseMapper;
    private final IMotDePasseService motDePasseService;
    private final IEventPublisher eventPublisher;
    private final SessionEventPublisher sessionEventPublisher;
    private final GatewayGeoLocationClient geoLocationClient;
    private final AuthMetrics authMetrics;
    private final IAccountLockoutService accountLockoutService;
    private final IMessagerieSortante messagerie;
    private final ISecondFacteurService secondFacteurService;

    /**
     * Appareils de confiance : voir {@link IAppareilDeConfianceService}.
     *
     * <p>Consulte sur le chemin de connexion, ce qui est la raison pour laquelle
     * cette donnee vit dans auth-service et non dans security-service — un appel
     * reseau par connexion serait inacceptable, et une panne de ce service
     * empecherait toute connexion.
     */
    private final IAppareilDeConfianceService appareilDeConfianceService;

    /**
     * Alertes de securite : voir {@link IAlerteDeSecuriteService}.
     *
     * <p>Jamais sur le chemin d'une decision : ce service ne refuse rien, il
     * rend visible ce qui serait passe inaperçu. Un echec d'envoi n'interrompt
     * donc aucune operation — mais il est compte, parce qu'une alerte qui ne
     * part plus rend les detournements de compte silencieux a nouveau.
     */
    private final IAlerteDeSecuriteService alerteDeSecuriteService;

    /**
     * Politique de sécurité publiée (console d'administration). Décide ici si la
     * vérification du contact est <b>obligatoire</b> avant connexion.
     */
    private final com.restart.auth_service.service.securite.CachePolitiqueAuth politiqueAuth;
    // Pour rendre ATOMIQUE la seule phase de succès d'un changement/réinit de mot
    // de passe (nouveau hash + révocation des sessions) sans remettre une
    // transaction sur la phase de vérification (qui annulerait l'incrément
    // d'échec). Voir changerMotDePasse.
    private final ReactiveTransactionManager transactionManager;

    // ==========================================================
    // Connexion par mot de passe
    // ==========================================================

    // PAS de @Transactional sur la connexion : la phase de VÉRIFICATION
    // d'identifiants ne doit pas être transactionnelle.
    //
    // Sur mauvais mot de passe, le flux incrémente failed_login_attempts
    // (handleFailedLogin -> enregistrerEchec) puis se termine par
    // Mono.error(INVALID_CREDENTIALS). Si la méthode était @Transactional, ce
    // rollback annulait l'incrément : le seuil n'était jamais atteint et le
    // verrouillage anti-force-brute ne se déclenchait jamais. Hors transaction,
    // chaque écriture (libération de verrou expiré, incrément d'échec) auto-commite
    // et survit à l'erreur de refus. C'est le patron déjà retenu pour le compteur
    // d'essais OTP (VerificationCodeServiceImpl).
    //
    // On ne tente PAS de n'isoler que l'écriture d'échec en REQUIRES_NEW : ce
    // serait une transaction imbriquée sur une connexion distincte, qui se
    // bloquerait sur le verrou de ligne tenu par la libération de verrou expiré
    // faite plus haut dans la même requête (interblocage + risque d'épuisement du
    // pool). Les écritures de connexion sont des mises à jour de ligne unique,
    // sans invariant multi-écritures à protéger : l'auto-commit convient.
    @Override
    public Mono<AuthResponse> login(LoginRequest request, String ipAddress, String userAgent) {
        String identifiant = identifiantDe(request);
        log.info(ServiceConstants.LOG_INFO_LOGIN_ATTEMPT, identifiant);

        return IdentifiantDeCompte.resoudre(userRepository, identifiant)
                .switchIfEmpty(Mono.defer(() -> userNotFound(
                        identifiant, request.getPassword(), ipAddress, userAgent)))
                .flatMap(user -> ensureNotLocked(user)
                        .flatMap(unlocked -> verifyPassword(unlocked, request.getPassword(), ipAddress, userAgent))
                        .flatMap(verifie -> ensureVerifiedAndActive(verifie, identifiant))
                        // Le second facteur est oppose ICI, et il manquait.
                        //
                        // Ce chemin ne l'a jamais verifie : il lisait le mot de
                        // passe, l'etat du compte, et emettait le jeton. Un
                        // compte d'administration dont le second facteur etait
                        // enrole se connectait donc par /auth/login avec le mot
                        // de passe SEUL — le second facteur n'etait oppose que
                        // sur /auth/admin/login, qu'un attaquant n'a aucune
                        // raison d'emprunter.
                        //
                        // Oppose a TOUS les comptes et non aux seuls
                        // administrateurs : la verification ne fait rien quand
                        // le second facteur n'est pas enrole, et une regle
                        // conditionnee a un role est une regle qu'on contourne
                        // en changeant de role.
                        // Un appareil de confiance dispense du second facteur,
                        // et de lui SEUL : le mot de passe a deja ete verifie
                        // plus haut. Un jeton d'appareil vole ne suffit donc
                        // pas a entrer.
                        //
                        // La dispense passe par `verifier` quand le jeton n'est
                        // pas reconnu, ce qui couvre tous les cas douteux —
                        // jeton absent, perime, revoque, ou appartenant a un
                        // autre compte. `estDeConfiance` ne leve jamais : un
                        // jeton invalide signifie « demandez le code », ce qui
                        // est le comportement par defaut.
                        .flatMap(actif -> appareilDeConfianceService
                                .estDeConfiance(actif.getId(), request.getDeviceToken())
                                .flatMap(deConfiance -> gererSecondFacteur(
                                        actif, Boolean.TRUE.equals(deConfiance),
                                        request, ipAddress, userAgent))));
    }

    /**
     * Après le mot de passe : décide si un second facteur est requis, et lequel.
     *
     * <p>Par défaut aucun 2FA n'est activé et la connexion aboutit. Si le compte a
     * activé au moins une méthode (TOTP, SMS, e-mail) et que l'appareil n'est pas
     * de confiance : un code TOTP fourni EN LIGNE (et TOTP activé) est vérifié
     * ici ; sinon on NE délivre PAS de jetons et on renvoie {@code twoFactorRequired}
     * avec la liste des méthodes activées — SMS et e-mail s'achèvent alors sur
     * leurs endpoints {@code auth-verify} (mot de passe + code).
     *
     * <p>Tout se décide avec les drapeaux du compte, LUS LOCALEMENT : aucun appel
     * à un autre service sur le chemin de connexion. C'est le bounded context du
     * second facteur, déjà détenu par auth-service.
     */
    private Mono<AuthResponse> gererSecondFacteur(User user, boolean deConfiance,
                                                  LoginRequest request, String ipAddress, String userAgent) {
        if (deConfiance) {
            return finaliserConnexion(user, ipAddress, userAgent);
        }
        java.util.List<String> methodes = methodes2faActivees(user);
        if (methodes.isEmpty()) {
            // Le second facteur est-il OBLIGATOIRE pour ce compte ? La politique
            // publiée décide, par public : admin (repli true — un compte
            // d'administration doit porter un second facteur, c'est le trou
            // observé du super-admin entrant avec « 000000 ») et client (repli
            // false — 2FA opt-in par défaut). Quand il est obligatoire mais non
            // enrôlé, on REFUSE et on force l'enrôlement.
            //
            // La règle n'est plus codée en dur au rôle : l'administration peut,
            // via la console, exiger le 2FA des clients aussi. Un rôle ne se
            // change pas soi-même (SUPER_ADMIN vient du seeder, ADMIN d'une
            // attribution), donc le contournement par changement de rôle ne tient
            // pas pour la part admin.
            boolean estSuperAdmin = UserRole.SUPER_ADMIN.equals(user.getRole());
            boolean estAdmin = user.getRole() != null && user.getRole().estRoleDAdministration();
            // PLANCHER NON NÉGOCIABLE : le SUPER_ADMIN exige TOUJOURS un second
            // facteur, quelle que soit la politique publiée. C'est l'autorité de
            // secours (elle seule débloque les autres administrateurs) ; laisser
            // une valeur de politique la faire tomber sous le 2FA rendrait le
            // mot de passe seul suffisant sur le compte le plus sensible —
            // précisément la régression que ce plancher interdit. La politique ne
            // pilote donc que l'ADMIN ordinaire (repli true) et le CLIENT (repli
            // false).
            boolean obligatoire = estSuperAdmin
                    || (estAdmin
                        ? politiqueAuth.deuxiemeFacteurObligatoireAdmin()
                        : politiqueAuth.deuxiemeFacteurObligatoireUtilisateur());
            if (obligatoire) {
                return Mono.error(new AuthException(estAdmin
                        ? ErrorCode.ADMIN_2FA_REQUIS
                        : ErrorCode.UTILISATEUR_2FA_REQUIS));
            }
            return finaliserConnexion(user, ipAddress, userAgent);
        }
        String totpCode = request.getTotpCode();
        if (methodes.contains(ServiceConstants.METHODE_2FA_TOTP)
                && totpCode != null && !totpCode.isBlank()) {
            return secondFacteurService.verifier(user, totpCode, ipAddress)
                    .flatMap(verifie -> finaliserConnexion(verifie, ipAddress, userAgent));
        }
        return Mono.just(AuthResponse.builder()
                .twoFactorRequired(true)
                .availableMethods(methodes)
                .build());
    }

    /** Les méthodes de second facteur activées sur ce compte, dans un ordre stable. */
    private java.util.List<String> methodes2faActivees(User user) {
        java.util.List<String> methodes = new java.util.ArrayList<>();
        if (Boolean.TRUE.equals(user.getTotpEnabled())) {
            methodes.add(ServiceConstants.METHODE_2FA_TOTP);
        }
        if (Boolean.TRUE.equals(user.getTwofaSmsEnabled())) {
            methodes.add(ServiceConstants.METHODE_2FA_SMS);
        }
        if (Boolean.TRUE.equals(user.getTwofaEmailEnabled())) {
            methodes.add(ServiceConstants.METHODE_2FA_EMAIL);
        }
        return methodes;
    }

    /** Finalise une connexion réussie : remet le compteur, journalise, géo, alerte, jetons. */
    private Mono<AuthResponse> finaliserConnexion(User user, String ipAddress, String userAgent) {
        // Le changement de mot de passe obligatoire est opposé dans
        // generateAuthResponse (le point qui draine TOUS les chemins d'émission
        // de jeton, refreshToken compris), pas ici : finaliserConnexion n'est
        // qu'un de ces chemins.
        user.setFailedLoginAttempts(0);
        user.setLastLogin(LocalDateTime.now());
        return userRepository.save(user)
                .flatMap(saved -> journaliserEtRendreLaGeo(saved, EventType.LOGIN, ipAddress, userAgent)
                        .flatMap(geo -> publishLoginEvent(saved, ipAddress, userAgent)
                                .then(alerterConnexion(saved,
                                        com.restart.auth_service.dto.ContexteDeSecurite.de(
                                                ipAddress, userAgent, geo.orElse(null))))
                                .then(Mono.fromRunnable(
                                        () -> authMetrics.recordLoginSuccess("credentials")))
                                .then(generateAuthResponse(saved, ipAddress, userAgent))));
    }

    /**
     * Alerte de connexion, avec détection du NOUVEL appareil.
     *
     * <p>L'identifiant d'appareil ({@code X-Device-Id}) voyage par le contexte
     * Reactor (posé par le contrôleur). Un appareil JAMAIS vu déclenche l'alerte
     * « nouvel appareil » — riche, multi-canal, avec l'action « ce n'est pas moi »
     * qui révoque cet appareil. Un appareil connu, ou l'absence d'identifiant,
     * retombe sur l'alerte « chaque connexion » habituelle, gouvernée par la
     * préférence du compte.
     */
    private Mono<Void> alerterConnexion(User user,
            com.restart.auth_service.dto.ContexteDeSecurite contexte) {
        return Mono.deferContextual(vue -> {
            String deviceId = vue
                    .getOrEmpty(com.restart.auth_service.util.ReactiveRequestUtil.CLE_CONTEXTE_DEVICE_ID)
                    .map(Object::toString)
                    .orElse(null);
            if (deviceId == null || deviceId.isBlank()) {
                return alerteDeSecuriteService.nouvelleConnexion(user, contexte);
            }
            return refreshTokenService.appareilDejaVu(user.getId(), deviceId)
                    .flatMap(connu -> Boolean.TRUE.equals(connu)
                            ? alerteDeSecuriteService.nouvelleConnexion(user, contexte)
                            : alerteDeSecuriteService.nouvelleConnexionNouvelAppareil(
                                    user, contexte, deviceId));
        });
    }

    /**
     * Designateur de compte retenu : {@code identifier} s'il est fourni, sinon
     * {@code phoneNumber}.
     *
     * <p>{@code identifier} est prioritaire parce qu'il est le champ explicite :
     * un appelant qui le remplit designe le compte sciemment. {@code phoneNumber}
     * reste accepte pour ne pas casser les integrations existantes du SDK.
     *
     * <p>Rend une chaine vide plutot que {@code null} quand les deux manquent :
     * {@code IdentifiantDeCompte.resoudre} traite ce cas comme un compte inconnu, donc le
     * refus est le refus uniforme. La validation du corps l'a de toute façon
     * deja rejete en 400 (voir {@code LoginRequest.isIdentifiantFourni}) — ce
     * repli n'existe que pour les appels directs au service, dont les tests.
     */
    private String identifiantDe(LoginRequest request) {
        String identifier = request.getIdentifier();
        if (identifier != null && !identifier.isBlank()) {
            return identifier;
        }
        String phoneNumber = request.getPhoneNumber();
        return phoneNumber != null ? phoneNumber : "";
    }

    /**
     * Utilisateur inconnu : on journalise l'échec et on renvoie la même erreur
     * qu'un mot de passe invalide, pour ne pas révéler l'existence du compte.
     *
     * <p>Le code d'erreur etait deja uniforme ({@code INVALID_CREDENTIALS}),
     * mais le TEMPS ne l'etait pas : un compte inconnu revenait sans payer le
     * BCrypt (~241 ms) qu'un compte existant paie a chaque tentative. Cet ecart
     * de latence disait « ce compte existe » aussi surement qu'un code d'erreur
     * different. {@code egaliserLeTemps} fait le meme calcul contre une empreinte
     * factice, pour que les deux chemins repondent au meme rythme.
     */
    private Mono<User> userNotFound(String phoneNumber, String motDePasse,
                                    String ipAddress, String userAgent) {
        return motDePasseService.egaliserLeTemps(motDePasse)
                .then(authenticationLogService.logAuthenticationEvent(
                        null, phoneNumber, EventType.LOGIN, Status.FAILED,
                        ipAddress, userAgent, AppConstants.USER_NOT_FOUND_MESSAGE))
                .then(Mono.fromRunnable(() -> authMetrics.recordLoginFailure("credentials", "user_not_found")))
                .then(Mono.error(new AuthException(ErrorCode.INVALID_CREDENTIALS)));
    }

    /**
     * Verrouillage de compte : refus tant que la période court, déverrouillage
     * automatique une fois échue.
     */
    /**
     * Formule la réponse selon que l'envoi a réellement eu lieu.
     *
     * <p>Annoncer « Code OTP envoyé par SMS » alors que {@code sms.enabled} est
     * faux faisait attendre un message qui ne partait pas. Le code est bien
     * généré : c'est l'<b>envoi</b> qui n'a pas lieu, et la réponse le dit.
     */
    /*
     * `messageDEnvoiOtp()` a disparu.
     *
     * Elle lisait `envoiSmsActif()`, un interrupteur de CONFIGURATION, et ne
     * connaissait donc qu'une des quatre raisons de ne rien envoyer. Un numero
     * hors liste autorisee, un plafond journalier atteint ou un fournisseur mal
     * configure produisaient tous « Code OTP envoyé par SMS » — et la personne
     * attendait un message qui n'arriverait jamais.
     *
     * La reponse est desormais formulee depuis EnvoiDuCode, qui porte ce qui est
     * REELLEMENT parti, canal par canal. La regle « si ce n'est pas parti, le
     * dire » est posee une seule fois, dans ce type.
     */

    private Mono<User> ensureNotLocked(User user) {
        // Delegue : la regle de verrouillage n'a plus qu'un seul detenteur.
        //
        // Cette methode en portait sa propre copie, avec son propre seuil
        // (AppConstants.MAX_FAILED_LOGIN_ATTEMPTS) tandis que
        // AccountLockoutServiceImpl lisait auth.lockout.max-attempts. Deux
        // valeurs a maintenir d'accord pour une meme regle, et deux magasins
        // qui ne se rencontraient jamais : c'est de la que venait un
        // verrouillage administrateur qui ne verrouillait personne.
        return accountLockoutService.assurerNonVerrouille(user);
    }

    /**
     * Verification du mot de passe, portee hors de l'EventLoop.
     *
     * <p>Elle appelait {@code passwordEncoder.matches} en ligne, donc 241 ms de
     * calcul sur un thread d'EventLoop Netty par tentative. Voir
     * {@link IMotDePasseService} pour la mesure et ses consequences.
     */
    private Mono<User> verifyPassword(User user, String rawPassword, String ipAddress, String userAgent) {
        return motDePasseService.correspond(rawPassword, user.getPasswordHash())
                .flatMap(concorde -> {
                    if (Boolean.TRUE.equals(concorde)) {
                        return Mono.just(user);
                    }
                    return handleFailedLogin(user, ipAddress, userAgent)
                            .then(Mono.fromRunnable(() ->
                                    authMetrics.recordLoginFailure("credentials", "invalid_password")))
                            .then(Mono.error(new AuthException(ErrorCode.INVALID_CREDENTIALS)));
                });
    }

    private Mono<User> ensureVerifiedAndActive(User user, String identifiant) {
        // Le canal UTILISE pour se connecter doit etre verifie — pas « un canal
        // quelconque ».
        //
        // La version precedente acceptait la connexion des qu'UN canal etait
        // verifie (telephone OU adresse). Elle corrigeait un vrai defaut — un
        // compte cree par courriel, dont le telephone n'est pas verifie, etait
        // bloque au login — mais ouvrait une faille symetrique : ce meme compte
        // se connectait PAR SON NUMERO jamais verifie, l'adresse verifiee
        // couvrant une porte qu'elle n'aurait pas du couvrir. S'authentifier par
        // un canal qu'on n'a pas prouve tenir est precisement ce qu'on interdit.
        //
        // On exige donc la verification du canal de l'IDENTIFIANT presente, lu
        // comme ailleurs (une arobase = adresse, sinon numero — voir
        // IdentifiantDeCompte). Un compte cree par courriel se connecte toujours
        // par son adresse ; il ne peut plus se connecter par un numero non
        // verifie. L'appareil de confiance n'y change rien : il ne dispense que
        // du second facteur, en aval.
        boolean parAdresse = identifiant != null && identifiant.contains("@");
        // La politique de securite decide si la verification du canal est
        // OBLIGATOIRE avant connexion (console d'administration). Quand elle ne
        // l'exige pas, un compte peut se connecter par un canal non encore
        // verifie. Repli SUR : si la politique est illisible, on exige la
        // verification (comportement strict precedent), jamais l'inverse.
        boolean obligatoire = parAdresse
                ? politiqueAuth.emailConfirmeObligatoire()
                : politiqueAuth.telephoneConfirmeObligatoire();
        boolean canalVerifie = parAdresse
                ? Boolean.TRUE.equals(user.getIsEmailVerified())
                : Boolean.TRUE.equals(user.getIsPhoneVerified());
        if (obligatoire && !canalVerifie) {
            return Mono.error(new AuthException(
                    parAdresse ? ErrorCode.EMAIL_NOT_VERIFIED : ErrorCode.PHONE_NOT_VERIFIED));
        }
        if (!Boolean.TRUE.equals(user.getIsActive())) {
            return Mono.error(new AuthException(ErrorCode.ACCOUNT_DISABLED));
        }
        return Mono.just(user);
    }

    /**
     * Incrémente le compteur d'échecs et verrouille le compte au seuil atteint.
     */
    private Mono<Void> handleFailedLogin(User user, String ipAddress, String userAgent) {
        // Le COMPTAGE et le verrouillage sont delegues ; ce qui reste ici est
        // la journalisation metier et la metrique, qui n'appartiennent pas au
        // service de verrouillage.
        //
        // enregistrerEchec persiste l'entite : il n'y a plus de `save` ici, et
        // surtout plus de seconde ecriture concurrente sur la meme ligne.
        return accountLockoutService.enregistrerEchec(user)
                .flatMap(verrouille -> {
                    if (!Boolean.TRUE.equals(verrouille)) {
                        return Mono.<Void>empty();
                    }
                    return authenticationLogService.logAuthenticationEvent(
                                    user.getId(), user.getPhoneNumber(),
                                    EventType.ACCOUNT_LOCKED, Status.SUCCESS,
                                    ipAddress, userAgent,
                                    "Compte verrouillé après "
                                            + user.getFailedLoginAttempts()
                                            + " tentatives échouées")
                            // La metrique de verrouillage N'EST PLUS posee ici.
                            //
                            // Elle est passee chez AccountLockoutServiceImpl, qui
                            // detient la regle et par lequel passent tous les
                            // chemins. La laisser ici en plus ferait compter ce
                            // chemin DEUX fois et les autres zero — un ecart plus
                            // trompeur que l'absence de mesure.
                            .then();
                })
                // `then` souscrit a l'etape suivante meme sur une source vide :
                // l'echec se journalise qu'il y ait eu verrouillage ou non.
                .then(authenticationLogService.logAuthenticationEvent(
                        user.getId(), user.getPhoneNumber(), EventType.LOGIN, Status.FAILED,
                        ipAddress, userAgent, "Mot de passe incorrect"));
    }

    /**
     * Publication Kafka « best effort » : l'échec est journalisé mais n'interrompt
     * jamais l'authentification.
     */
    private Mono<Void> publishLoginEvent(User user, String ipAddress, String userAgent) {
        return Mono.fromRunnable(() -> eventPublisher.publishUserLoggedIn(
                        UserLoggedInEvent.builder()
                                .authUserId(user.getId())
                                .loginAt(LocalDateTime.now())
                                .ipAddress(ipAddress)
                                .userAgent(userAgent)
                                .build()))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> {
                    log.error(ServiceConstants.LOG_ERROR_EVENT_PUBLISH_FAILED, error);
                    return Mono.empty();
                })
                .then();
    }

    private Mono<Void> publishUserCreatedEvent(User user) {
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
                .doOnSuccess(unused -> log.info("Événement UserCreated publié pour: {}", user.getPhoneNumber()))
                .onErrorResume(error -> {
                    log.error("Erreur lors de la publication de l'événement UserCreated", error);
                    return Mono.empty();
                })
                .then();
    }

    /**
     * Émet l'access token et le refresh token de la session.
     */
    private Mono<AuthResponse> generateAuthResponse(User user, String ipAddress, String userAgent) {
        // GARDE-FOU FINAL : ce point est le SEUL qu'empruntent tous les chemins
        // d'émission de jeton (login mot de passe, OTP téléphone/e-mail,
        // inscription) avant de rendre un jeton. Deux refus y convergent, une
        // fois pour toutes :
        //
        //  1. CHANGEMENT DE MOT DE PASSE OBLIGATOIRE (fuite de base, compte
        //     réinitialisé par un administrateur). Placé ICI et non dans
        //     finaliserConnexion : finaliserConnexion ne couvre pas tous les
        //     chemins (ex. refreshToken l'évite), alors que ce point les draine.
        //  2. COMPTE VERROUILLÉ (« ce n'est pas moi ») : les parcours OTP ne le
        //     vérifiaient pas en amont, seul ce point les couvre tous.
        if (Boolean.TRUE.equals(user.getMustChangePassword())) {
            authMetrics.recordTentativeBloquee("mot_de_passe_a_changer");
            return Mono.error(new AuthException(ErrorCode.MOT_DE_PASSE_A_CHANGER));
        }
        return ensureNotLocked(user)
                .flatMap(compte -> jwtService.generateToken(compte)
                        .flatMap(accessToken -> refreshTokenService.createRefreshToken(compte, ipAddress, userAgent,
                                        jwtService.getTokenIdFromToken(accessToken))
                                .map(refreshToken -> authResponseMapper.toAuthResponse(
                                        accessToken, refreshToken, jwtService.getExpirationMs() / 1000, compte))));
    }

    /**
     * Journalise un événement en l'enrichissant de la géolocalisation quand elle
     * est disponible.
     *
     * <p>La géolocalisation est « best effort » : échec réseau ou IP locale donnent
     * un log sans données de localisation, jamais une erreur.
     *
     * <p>On passe par {@link java.util.Optional} plutôt que par
     * {@code switchIfEmpty} : la méthode de journalisation renvoie un
     * {@code Mono<Void>}, toujours vide, ce qui déclencherait systématiquement la
     * branche de repli et produirait deux écritures.
     */
    private Mono<Void> logWithGeoLocation(User user, EventType eventType, String ipAddress, String userAgent) {
        return journaliserEtRendreLaGeo(user, eventType, ipAddress, userAgent).then();
    }

    /**
     * Journalise l'evenement et REND la geolocalisation obtenue.
     *
     * <p>Le chemin de connexion en a besoin deux fois : pour le journal, et pour
     * l'alerte de nouvelle connexion — « connexion depuis Bamako, Mali » est ce
     * qui permet a la personne de reconnaitre, ou non, sa propre action.
     *
     * <p>Rendue plutot que cherchee deux fois : un second appel au service de
     * geolocalisation doublerait la latence de la connexion, et pourrait rendre
     * une reponse differente de celle qui vient d'etre journalisee — le journal
     * et l'alerte raconteraient alors deux lieux pour un meme evenement.
     *
     * <p>Emet TOUJOURS, {@code Optional.empty()} quand la recherche a echoue :
     * un Mono vide ici ferait se terminer la connexion sans reponse.
     */
    private Mono<java.util.Optional<com.restart.auth_service.dto.request.GeoLocationData>>
            journaliserEtRendreLaGeo(User user, EventType eventType,
                                     String ipAddress, String userAgent) {
        return geoLocationClient.getGeoLocation(ipAddress)
                .onErrorResume(error -> {
                    log.warn("Failed to fetch geolocation for IP {}: {}", ipAddress, error.getMessage());
                    return Mono.empty();
                })
                .map(java.util.Optional::of)
                .defaultIfEmpty(java.util.Optional.empty())
                .flatMap(geoData -> authenticationLogService.logAuthenticationEvent(
                                user.getId(), user.getPhoneNumber(), eventType, Status.SUCCESS,
                                ipAddress, userAgent, geoData.orElse(null), null)
                        .thenReturn(geoData));
    }

    // ==========================================================
    // Mot de passe oublié
    // ==========================================================

    @Override
    @Transactional
    public Mono<VerificationResponse> initiateForgotPassword(ForgotPasswordRequest request) {
        // UN canal, et un seul : le @AssertTrue du DTO le garantit. On journalise
        // l'identifiant effectivement fourni, sans supposer lequel.
        boolean parAdresse = request.getEmail() != null && !request.getEmail().isBlank();
        String identifiant = parAdresse ? request.getEmail() : request.getPhoneNumber();
        log.info(ServiceConstants.LOG_INFO_FORGOT_PASSWORD, identifiant);

        // La reponse est IDENTIQUE, que le compte existe ou non.
        //
        // Mesure sur l'environnement de developpement, avant correction :
        //
        //   {"phoneNumber":"+22399999999"} -> 200 "Code envoye"
        //   {"phoneNumber":"+22399999998"} -> 404 "Utilisateur non trouve"
        //
        // N'importe qui pouvait donc determiner quels numeros sont inscrits, un
        // appel a la fois, sur un endpoint PUBLIC et sans rien forger. La meme
        // garde vaut pour l'adresse : une reponse qui differe dirait aussi
        // « cette adresse a un compte ».
        //
        // Le 409 de l'inscription est un compromis different et assume :
        // l'utilisateur doit savoir qu'il possede deja un compte, sinon il ne
        // peut pas se connecter. Ici, rien ne justifie de le reveler — l'appelant
        // n'a aucune decision a prendre selon que le compte existe.
        //
        // Ce que ce changement ne corrige PAS : le temps de reponse reste plus
        // long quand un code est reellement genere et envoye. Fermer ce canal
        // demanderait un delai constant, ce qui n'est pas fait ici.
        //
        // Par ADRESSE : on cherche le compte sur l'e-mail, et le numero FACTICE
        // (`tempPhoneFor`) force l'envoi par courriel seul — `sendCode` bascule
        // sur le canal e-mail des que le numero porte le prefixe `temp_`, et le
        // code est alors enregistre sous l'adresse, ce que le depot du mot de
        // passe ira valider par `validateCodeByEmail`.
        //
        // Par TELEPHONE : comportement d'origine inchange — SMS, plus le courriel
        // du compte en doublon de courtoisie.
        Mono<Void> envoi;
        if (parAdresse) {
            envoi = userRepository.findByEmail(request.getEmail())
                    .flatMap(user -> verificationCodeService.generateAndSendCode(
                            tempPhoneFor(request.getEmail()), request.getEmail(),
                            VerificationCodeType.PASSWORD_RESET))
                    .then();
        } else {
            envoi = userRepository.findByPhoneNumber(request.getPhoneNumber())
                    .flatMap(user -> verificationCodeService.generateAndSendCode(
                            request.getPhoneNumber(), user.getEmail(),
                            VerificationCodeType.PASSWORD_RESET))
                    .then();
        }

        // Compte inconnu : `envoi` se termine VIDE, on ne genere rien, on ne
        // journalise pas l'identifiant comme une erreur, et on rend la MEME
        // reponse. `thenReturn` leve si le mapper rend null — un defaut bruyant
        // valant mieux qu'une reponse vide qu'aucun appelant ne saurait lire.
        return envoi.thenReturn(verificationResponseMapper.toSuccessResponse(
                AppConstants.FORGOT_PASSWORD_NEUTRAL_MESSAGE,
                AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES));
    }

    @Override
    public Mono<VerificationResponse> renvoyerLeCode(
            com.restart.auth_service.dto.request.ResendCodeRequest request) {
        boolean parAdresse = request.getEmail() != null && !request.getEmail().isBlank();

        // Un canal, et un seul : le DTO le garantit par @AssertTrue. Le test
        // porte donc sur « lequel » et non sur « combien ».
        if (parAdresse) {
            return initiateEmailRegister(
                    com.restart.auth_service.dto.request.EmailOtpRequest.builder()
                            .email(request.getEmail())
                            .build());
        }
        return initiatePhoneRegister(PhoneAuthRequest.builder()
                .phoneNumber(request.getPhoneNumber())
                .countryCode(PhoneNumbers.prefixeIndicatif(request.getPhoneNumber()))
                .build());
    }

    // PAS de @Transactional, même raison que login() : le changement de mot de
    // passe vérifie le mot de passe courant et compte l'échec via
    // enregistrerEchec. Dans une transaction, l'erreur de refus annulait
    // l'incrément et le verrouillage ne se déclenchait pas ; isoler l'échec en
    // REQUIRES_NEW interbloquerait sur le verrou de ligne libéré en amont. Hors
    // transaction, l'incrément auto-commite et survit au refus.
    @Override
    public Mono<Void> changerMotDePasse(String userId,
                                        com.restart.auth_service.dto.request
                                                .ChangePasswordRequest request,
                                        com.restart.auth_service.dto
                                                .ContexteDeSecurite contexte) {
        // L'identifiant vient du jeton, jamais du corps : voir la javadoc du DTO.
        log.info("Changement de mot de passe demande par {}", userId);

        // Rend ATOMIQUE la seule phase de succès (nouveau hash + révocation des
        // sessions), sans transaction sur la vérification du mot de passe courant
        // (voir le commentaire au-dessus de la méthode : une transaction sur la
        // vérification annulerait l'incrément d'échec et rouvrirait l'oracle).
        TransactionalOperator tx = TransactionalOperator.create(transactionManager);

        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                // Le verrouillage s'applique : un compte verrouille ne doit pas
                // pouvoir changer son mot de passe pour echapper au verrou.
                .flatMap(this::ensureNotLocked)
                .flatMap(user -> motDePasseService
                        .correspond(request.getCurrentPassword(), user.getPasswordHash())
                        .flatMap(concorde -> {
                            if (!Boolean.TRUE.equals(concorde)) {
                                // L'echec est COMPTE, comme un echec de
                                // connexion. Sans cela, qui tient un jeton vole
                                // peut eprouver les mots de passe sans frein, et
                                // ce point d'entree devient un oracle. Hors
                                // transaction (voir ci-dessus) : l'increment
                                // auto-commite et survit a l'erreur de refus.
                                return accountLockoutService.enregistrerEchec(user)
                                        .then(Mono.error(new AuthException(
                                                ErrorCode.INVALID_CREDENTIALS)));
                            }
                            // Phase de SUCCES, rendue atomique : le nouveau hash ET
                            // la revocation des sessions commitent ensemble, ou pas
                            // du tout. Sans cela, un hash enregistre suivi d'une
                            // revocation echouee laisserait le NOUVEAU mot de passe
                            // actif pendant que les anciennes sessions survivent —
                            // exactement ce que le changement vise a empecher
                            // (souvent motive par un soupçon de compromission).
                            return motDePasseService.chiffrer(request.getNewPassword())
                                    .flatMap(empreinte -> {
                                        user.setPasswordHash(empreinte);
                                        // Changement obligatoire eventuel satisfait.
                                        user.setMustChangePassword(false);
                                        // Compteur d'echecs remis a zero : la preuve
                                        // de l'ancien mot de passe vient d'etre
                                        // apportee.
                                        user.setFailedLoginAttempts(0);
                                        return userRepository.save(user);
                                    })
                                    // Toutes les sessions fermees, celle de
                                    // l'appelant comprise : laisser vivre les autres
                                    // annulerait l'operation.
                                    .flatMap(enregistre -> refreshTokenService
                                            .revokeAllUserTokens(enregistre)
                                            .thenReturn(enregistre))
                                    .as(tx::transactional);
                        }))
                // L'alerte part APRES le commit, et ne peut pas faire echouer le
                // changement : le mot de passe a deja change. Une panne de SMTP qui
                // remonterait en erreur ferait croire a la personne que rien n'a
                // bouge, et elle reessaierait avec l'ancien.
                .flatMap(enregistre -> alerteDeSecuriteService.motDePasseModifie(
                        enregistre, contexte))
                .then(Mono.fromRunnable(authMetrics::recordPasswordReset))
                .doOnSuccess(unused -> log.info(
                        "Mot de passe change et sessions fermees pour {}", userId))
                .then();
    }

    @Override
    public Mono<Void> resetPassword(ResetPasswordRequest request,
                                    com.restart.auth_service.dto
                                            .ContexteDeSecurite contexte) {
        // UN canal, garanti par le @AssertTrue du DTO.
        boolean parAdresse = request.getEmail() != null && !request.getEmail().isBlank();
        String identifiant = parAdresse ? request.getEmail() : request.getPhoneNumber();
        log.info(ServiceConstants.LOG_INFO_RESET_PASSWORD, identifiant);

        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            return Mono.error(new AuthException(ErrorCode.VALIDATION_ERROR));
        }

        // Le code a ete stocke sous le NUMERO (voie SMS) ou sous l'ADRESSE (voie
        // courriel — il a voyage sous un numero factice). On le valide la ou il
        // vit, et on retrouve le compte par le meme identifiant.
        Mono<Void> validation = parAdresse
                ? verificationCodeService.validateCodeByEmail(
                        request.getEmail(), request.getCode(), VerificationCodeType.PASSWORD_RESET)
                : verificationCodeService.validateCode(
                        request.getPhoneNumber(), request.getCode(), VerificationCodeType.PASSWORD_RESET);
        Mono<User> compte = parAdresse
                ? userRepository.findByEmail(request.getEmail())
                : userRepository.findByPhoneNumber(request.getPhoneNumber());

        return validation
                .then(compte)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .flatMap(user -> motDePasseService.chiffrer(request.getNewPassword())
                        .flatMap(empreinte -> {
                            user.setPasswordHash(empreinte);
                            // L'utilisateur vient de poser un nouveau mot de passe :
                            // le changement obligatoire est satisfait. C'est LE
                            // chemin de déblocage (sans session) d'un compte marqué
                            // « doit changer » (fuite, réinitialisation admin).
                            user.setMustChangePassword(false);
                            user.setFailedLoginAttempts(0);
                            user.setIsLocked(false);
                            user.setLockedUntil(null);
                            return userRepository.save(user);
                        }))
                // Un changement de mot de passe invalide toutes les sessions ouvertes
                .flatMap(enregistre -> refreshTokenService.revokeAllUserTokens(enregistre)
                        // L'alerte compte DOUBLE sur ce chemin-ci.
                        //
                        // `changerMotDePasse` exige l'ancien mot de passe ;
                        // celui-ci n'exige qu'un code a usage unique (SMS OU
                        // courriel). C'est donc le chemin qu'emprunte une reprise
                        // de compte par interception du canal — SMS, carte SIM,
                        // ou boite aux lettres — et la seule chose qui la rende
                        // visible au titulaire est cette alerte. Elle part vers
                        // son adresse ET, quand on la connait, par un second
                        // canal, pour qu'un detournement d'un seul canal ne la
                        // masque pas.
                        .then(alerteDeSecuriteService.motDePasseModifie(
                                enregistre, contexte)))
                .then(Mono.fromRunnable(() -> authMetrics.recordPasswordReset()))
                .doOnSuccess(unused -> log.info(ServiceConstants.LOG_INFO_RESET_PASSWORD, identifiant))
                .then();
    }

    // ==========================================================
    // Rafraîchissement et déconnexion
    // ==========================================================

    @Override
    @Transactional
    public Mono<AuthResponse> refreshToken(String refreshTokenString, String ipAddress, String userAgent) {
        log.info(ServiceConstants.LOG_INFO_REFRESH_TOKEN,
                SecretMasking.masquer(refreshTokenString));

        return refreshTokenService.validateAndGetRefreshToken(refreshTokenString)
                // R2DBC : le token porte userId, plus l'entité User -> lecture explicite
                .flatMap(refreshToken -> userRepository.findById(refreshToken.getUserId())
                        .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                        // Le verrouillage est vérifié ICI aussi, et son absence était un
                        // contournement complet.
                        //
                        // `assurerNonVerrouille` était appelé par la connexion normale
                        // et par la connexion administrateur — deux chemins sur trois.
                        // Sur celui-ci, rien. Qui détenait déjà un refresh token
                        // continuait donc de renouveler son accès INDÉFINIMENT après le
                        // verrouillage de son compte : l'administrateur voyait « compte
                        // verrouillé » et la personne gardait l'accès.
                        //
                        // La protection existait, elle n'était simplement pas atteinte
                        // sur ce chemin.
                        .flatMap(this::ensureNotLocked)
                        // H4 : un compte DÉSACTIVÉ (banni/bloqué par l'administration
                        // via user-service → /internal/auth/.../actif/false) ne doit
                        // plus renouveler son accès. Sans ce contrôle, son refresh
                        // token (30 j) restait valide et le bannissement n'avait
                        // aucun effet côté auth.
                        .flatMap(user -> Boolean.TRUE.equals(user.getIsActive())
                                ? Mono.just(user)
                                : Mono.<User>error(new AuthException(ErrorCode.ACCOUNT_DISABLED)))
                        // Changement de mot de passe obligatoire : ce chemin ne
                        // passe pas par generateAuthResponse (il émet le jeton
                        // directement), donc la garde doit être posée ICI aussi —
                        // sinon un refresh token vivant renouvelle l'accès
                        // indéfiniment et contourne le forçage (le trou exact que
                        // le verrou avait déjà connu sur ce chemin).
                        .flatMap(user -> Boolean.TRUE.equals(user.getMustChangePassword())
                                ? Mono.<User>error(new AuthException(ErrorCode.MOT_DE_PASSE_A_CHANGER))
                                : Mono.just(user))
                        .flatMap(user -> jwtService.generateToken(user)
                                .flatMap(newAccessToken -> refreshTokenService
                                        // Nouveau jeton d'accès = nouveau jti : on le réécrit
                                        // sur la session. Sinon, fermer cette session plus
                                        // tard révoquerait le jeton d'accès REMPLACÉ, pas
                                        // celui en cours — l'expulsion ne serait pas immédiate.
                                        .majAccessJti(refreshToken,
                                                jwtService.getTokenIdFromToken(newAccessToken))
                                        .then(authenticationLogService.logAuthenticationEvent(
                                                user.getId(), user.getPhoneNumber(),
                                                EventType.REFRESH_TOKEN, Status.SUCCESS,
                                                ipAddress, userAgent, null))
                                        .thenReturn(authResponseMapper.toAuthResponse(
                                                newAccessToken, refreshTokenString,
                                                jwtService.getExpirationMs() / 1000, user)))));
    }

    @Override
    @Transactional
    public Mono<Void> logout(String refreshTokenString, String userId, String deviceId,
                             String ipAddress, String userAgent) {
        log.info(ServiceConstants.LOG_INFO_LOGOUT_SUCCESS, userId);

        boolean appareilConnu = deviceId != null && !deviceId.isBlank();

        // 1) TOUTE la famille de l'appareil, EN PREMIER et indépendamment du
        //    jeton présenté. Un renouvellement en vol a pu faire tourner le
        //    jeton de rafraîchissement : fermer par (userId, deviceId) coupe la
        //    session quoi qu'il arrive et couvre le jeton présenté lui-même s'il
        //    appartient à cet appareil.
        //
        //    Puis on avertit notification-service pour qu'il cesse de pousser
        //    vers cet appareil. On NE conditionne PAS l'événement au nombre de
        //    sessions coupées : le retrait aval est idempotent et borné à
        //    (userId, deviceId), et au logout courant le jeton présenté vient
        //    d'être révoqué — il ne compterait plus, ce qui laisserait le jeton
        //    push en place alors que l'appareil vient de se déconnecter.
        Mono<Void> revoquerLAppareil = appareilConnu
                ? refreshTokenService.revoquerSessionsDeLAppareil(userId, deviceId)
                        .then(sessionEventPublisher.publishRevoked(SessionRevokedEvent.of(
                                userId, deviceId, SessionRevokedEvent.Reason.LOGOUT)))
                : Mono.empty();

        // 2) Le jeton présenté : seule session identifiable d'un client SANS
        //    identifiant d'appareil (ancien client, OAuth2). On passe par la
        //    variante qui ne LÈVE PAS sur un jeton inconnu : dans la transaction
        //    partagée de logout, une erreur — même rattrapée — marquerait la
        //    transaction en rollback-only et annulerait la fermeture de la
        //    famille faite ci-dessus.
        Mono<Void> revoquerLePresente = refreshTokenString != null
                ? refreshTokenService.revoquerJetonSiPresent(refreshTokenString)
                : Mono.empty();

        return revoquerLAppareil
                .then(revoquerLePresente)
                .then(authenticationLogService.logAuthenticationEvent(
                        userId, null, EventType.LOGOUT, Status.SUCCESS, ipAddress, userAgent, null));
    }

    // ==========================================================
    // Profil
    // ==========================================================

    @Override
    public Mono<AuthResponse> getUserProfile(String userId) {
        log.info("Récupération du profil utilisateur: {}", userId);

        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .map(authResponseMapper::toAuthResponseWithUser);
    }

    @Override
    @Transactional
    public Mono<User> updateProfile(String userId, UpdateProfileRequest request,
                                    com.restart.auth_service.dto
                                            .ContexteDeSecurite contexte) {
        log.info(ServiceConstants.LOG_INFO_UPDATE_PROFILE, userId);

        // L'ADRESSE NE SE CHANGE PLUS ICI.
        //
        // Elle passait par cette route sur simple session, sans aucune preuve de
        // possession : une session detournee pouvait donc detourner l'adresse —
        // qui est un canal de reprise de compte (confirmation, alertes, et, si
        // verifiee, forgot-password). Le changement d'adresse a desormais son
        // parcours GARDE, jumeau du numero :
        // IConfirmationDeContactService.demanderChangementDEmail exige le mot de
        // passe et envoie un code a la NOUVELLE adresse. Cette route ne touche
        // plus que les champs de profil, qui ne sont pas des canaux de reprise.
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .flatMap(user -> {
                    if (request.getFirstName() != null) {
                        user.setFirstName(request.getFirstName());
                    }
                    if (request.getLastName() != null) {
                        user.setLastName(request.getLastName());
                    }
                    return userRepository.save(user);
                })
                .doOnSuccess(saved -> log.info(ServiceConstants.LOG_INFO_UPDATE_PROFILE, userId));
    }

    // ==========================================================
    // Parcours téléphone (OTP)
    // ==========================================================

    @Override
    @Transactional
    public Mono<VerificationResponse> initiatePhoneAuth(PhoneAuthRequest request) {
        log.info(ServiceConstants.LOG_INFO_PHONE_AUTH_REQUEST, request.getPhoneNumber());

        // Compte INCONNU : meme reponse qu'un compte existant, et aucun code
        // genere. Le chemin repondait avant USER_NOT_FOUND (404), ce qui laissait
        // enumerer les numeros inscrits un appel a la fois — meme defaut que
        // `initiateForgotPassword`, deja ferme de la meme façon. La reponse
        // nominale « envoye par SMS » est renvoyee a l'identique, donc rien ne
        // distingue un numero connu d'un inconnu.
        return userRepository.findByPhoneNumber(request.getPhoneNumber())
                .flatMap(user -> verificationCodeService.generateAndSendCode(
                                request.getPhoneNumber(), user.getEmail(),
                                VerificationCodeType.PHONE_VERIFICATION)
                        // `map` et non `thenReturn` : la reponse du cas connu
                        // depend de ce qui est REELLEMENT parti (SMS accepte ou
                        // non), regle portee par EnvoiDuCode.
                        .map(envoi -> verificationResponseMapper.toSuccessResponse(
                                IVerificationCodeService.EnvoiDuCode.message(
                                        envoi.smsAccepte(), AppConstants.OTP_ENVOYE_PAR_SMS),
                                AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES)))
                .switchIfEmpty(Mono.fromSupplier(() ->
                        verificationResponseMapper.toSuccessResponse(
                                AppConstants.OTP_ENVOYE_PAR_SMS,
                                AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES)));
    }

    // PAS de @Transactional, même raison que login() : verifyPassword compte
    // l'échec de mot de passe (enregistrerEchec) PUIS lève une erreur sur refus ;
    // en transaction, le rollback annulait l'incrément et ce chemin OTP redevenait
    // un brute-force de mot de passe sans verrouillage. La phase de succès (save +
    // generateAuthResponse) n'exige pas d'atomicité — login fait de même sans
    // transaction.
    @Override
    public Mono<AuthResponse> verifyPhoneAuth(PhoneAuthVerifyRequest request, String ipAddress, String userAgent) {
        log.info(ServiceConstants.LOG_INFO_PHONE_AUTH_VERIFY, request.getPhoneNumber());

        return userRepository.findByPhoneNumber(request.getPhoneNumber())
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .flatMap(user -> {
                    if (!Boolean.TRUE.equals(user.getIsActive())) {
                        return Mono.error(new AuthException(ErrorCode.ACCOUNT_DISABLED));
                    }
                    // H2 : le VERROU est opposé AVANT le mot de passe, comme sur
                    // /login. Sans cela, ce chemin permettait un brute-force de
                    // mot de passe sans jamais verrouiller le compte, et servait
                    // d'oracle de validité du mot de passe sur un compte déjà
                    // verrouillé. Le mot de passe est vérifié AVANT l'OTP : un OTP
                    // intercepté ne suffit pas à ouvrir une session.
                    return ensureNotLocked(user)
                            .flatMap(deverrouille -> verifyPassword(
                                    deverrouille, request.getPassword(), ipAddress, userAgent));
                })
                .flatMap(user -> verificationCodeService.validateCode(
                                request.getPhoneNumber(), request.getOtp(),
                                VerificationCodeType.PHONE_VERIFICATION)
                        .thenReturn(user))
                .flatMap(user -> {
                    user.setFailedLoginAttempts(0);
                    user.setLastLogin(LocalDateTime.now());
                    // LE NUMERO EST DESORMAIS VERIFIE, comme le fait deja
                    // verifyEmailAuth pour l'adresse. Recevoir le code sur ce
                    // numero EST la preuve de possession : le laisser a faux
                    // enfermait un compte cree par courriel hors de la connexion
                    // par mot de passe + telephone (bloquee par
                    // ensureVerifiedAndActive), alors qu'il vient justement de
                    // prouver qu'il detient le numero.
                    user.setIsPhoneVerified(true);
                    return userRepository.save(user);
                })
                .flatMap(user -> authenticationLogService.logAuthenticationEvent(
                                user.getId(), user.getPhoneNumber(), EventType.LOGIN, Status.SUCCESS,
                                ipAddress, userAgent, null)
                        .then(Mono.fromRunnable(() -> authMetrics.recordLoginSuccess("phone")))
                        .then(generateAuthResponse(user, ipAddress, userAgent)));
    }

    @Override
    @Transactional
    public Mono<VerificationResponse> initiatePhoneRegister(PhoneAuthRequest request) {
        log.info(ServiceConstants.LOG_INFO_PHONE_REGISTER_REQUEST, request.getPhoneNumber());

        return userRepository.existsByPhoneNumber(request.getPhoneNumber())
                .flatMap(exists -> Boolean.TRUE.equals(exists)
                        ? Mono.error(new AuthException(ErrorCode.PHONE_ALREADY_EXISTS))
                        : verificationCodeService.generateAndSendCode(
                                request.getPhoneNumber(), null, VerificationCodeType.REGISTRATION))
                // `recordOtpSent` a ete RETIRE d'ici. VerificationCodeServiceImpl
                // le pose deja pour chaque envoi : ce chemin comptait donc
                // DOUBLE, et le panneau Grafana affichait deux fois le nombre
                // reel d'OTP d'inscription. La metrique appartient a qui envoie.
                .map(envoi -> verificationResponseMapper.toSuccessResponse(
                        IVerificationCodeService.EnvoiDuCode.message(
                                envoi.smsAccepte(), AppConstants.OTP_ENVOYE_PAR_SMS),
                        AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES));
    }

    @Override
    @Transactional
    public Mono<AuthResponse> verifyPhoneRegister(PhoneRegisterVerifyRequest request,
                                                  String ipAddress, String userAgent) {
        log.info(ServiceConstants.LOG_INFO_PHONE_REGISTER_VERIFY, request.getPhoneNumber());

        return verificationCodeService.validateCode(
                        request.getPhoneNumber(), request.getOtp(), VerificationCodeType.REGISTRATION)
                .then(userRepository.existsByPhoneNumber(request.getPhoneNumber()))
                .flatMap(exists -> {
                    if (Boolean.TRUE.equals(exists)) {
                        return Mono.error(new AuthException(ErrorCode.PHONE_ALREADY_EXISTS));
                    }

                    return motDePasseService.chiffrer(request.getPassword())
                            .map(empreinte -> User.builder()
                                    .phoneNumber(request.getPhoneNumber())
                                    .countryCode(PhoneNumbers.prefixeIndicatif(
                                            request.getPhoneNumber()))
                                    .passwordHash(empreinte)
                                    .role(roleDUneInscription(null))
                                    .isPhoneVerified(true)
                                    .termsAcceptedAt(LocalDateTime.now())
                                    .termsVersion(AppConstants.CGU_VERSION)
                                    .registrationMethod(AppConstants.REGISTRATION_METHOD_PHONE)
                                    .build())
                            .flatMap(userRepository::save);
                })
                // publishUserCreatedEvent EST OBLIGATOIRE ICI, ET IL MANQUAIT.
                //
                // Le chemin courriel le publiait, celui-ci non. Consequence
                // mesuree : un compte cree par telephone — la voie principale
                // au Mali — n'avait AUCUN profil chez user-service.
                //
                //     GET /users/me -> 404 « Utilisateur introuvable avec
                //                      authUserId: 6bfd22da-… »
                //
                // Et ce n'est pas qu'un ecran vide. user-service est le
                // detenteur du PAYS de la personne, que market-service lit
                // pour sa portee de catalogue et qu'order-service lit pour
                // creer une commande. Sans profil, l'inscription aboutissait,
                // la session s'ouvrait, et plus rien de personnel ne
                // fonctionnait ensuite.
                //
                // Rien n'echouait a l'inscription : elle rendait 200 avec un
                // jeton valide. Le defaut n'apparaissait qu'au premier appel
                // qui lit le profil, et ressemblait alors a une panne de
                // user-service.
                .flatMap(user -> publishUserCreatedEvent(user)
                        .then(logWithGeoLocation(user, EventType.REGISTER, ipAddress, userAgent))
                        .then(Mono.fromRunnable(() -> {
                            authMetrics.recordRegistration("phone");
                            authMetrics.recordOtpVerification(true);
                        }))
                        .then(generateAuthResponse(user, ipAddress, userAgent)));
    }

    // ==========================================================
    // Parcours email (OTP)
    // ==========================================================

    @Override
    @Transactional
    public Mono<VerificationResponse> initiateEmailAuth(EmailAuthRequest request) {
        log.info("Demande d'authentification par email: {}", request.getEmail());

        // Compte INCONNU : meme reponse, aucun code genere — jumeau de
        // `initiatePhoneAuth`. Une adresse inconnue qui recevrait 404 dirait
        // « cette adresse a un compte ».
        return userRepository.findByEmail(request.getEmail())
                .flatMap(user -> verificationCodeService.generateAndSendCode(
                                tempPhoneFor(request.getEmail()), request.getEmail(),
                                VerificationCodeType.EMAIL_VERIFICATION)
                        // Le message du cas connu suit ce qui est reellement parti.
                        .map(envoi -> verificationResponseMapper.toSuccessResponse(
                                IVerificationCodeService.EnvoiDuCode.message(
                                        envoi.courrielAccepte(), AppConstants.OTP_ENVOYE_PAR_COURRIEL),
                                AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES)))
                .switchIfEmpty(Mono.fromSupplier(() ->
                        verificationResponseMapper.toSuccessResponse(
                                AppConstants.OTP_ENVOYE_PAR_COURRIEL,
                                AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES)));
    }

    // PAS de @Transactional, même raison que verifyPhoneAuth : le rollback sur
    // refus de mot de passe annulait l'incrément d'échec et rouvrait un
    // brute-force sans verrouillage. Phase de succès sans atomicité requise.
    @Override
    public Mono<AuthResponse> verifyEmailAuth(EmailAuthVerifyRequest request,
                                              String ipAddress, String userAgent) {
        log.info("Vérification OTP et authentification par email: {}", request.getEmail());

        return userRepository.findByEmail(request.getEmail())
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                .flatMap(user -> {
                    if (!Boolean.TRUE.equals(user.getIsActive())) {
                        return Mono.error(new AuthException(ErrorCode.ACCOUNT_DISABLED));
                    }
                    // H2 : verrou AVANT le mot de passe (comme /login) — sinon ce
                    // chemin permet un brute-force sans verrouillage et un oracle
                    // de mot de passe sur un compte verrouillé.
                    return ensureNotLocked(user)
                            .flatMap(deverrouille -> verifyPassword(
                                    deverrouille, request.getPassword(), ipAddress, userAgent));
                })
                .flatMap(user -> verificationCodeService.validateCodeByEmail(
                                request.getEmail(), request.getOtp(),
                                VerificationCodeType.EMAIL_VERIFICATION)
                        .thenReturn(user))
                .flatMap(user -> {
                    user.setFailedLoginAttempts(0);
                    user.setLastLogin(LocalDateTime.now());
                    user.setIsEmailVerified(true);
                    return userRepository.save(user);
                })
                .flatMap(user -> logWithGeoLocation(user, EventType.LOGIN, ipAddress, userAgent)
                        .then(Mono.fromRunnable(() -> authMetrics.recordLoginSuccess("email")))
                        .then(generateAuthResponse(user, ipAddress, userAgent)));
    }

    @Override
    @Transactional
    public Mono<VerificationResponse> initiateEmailRegister(EmailOtpRequest request) {
        log.info("Demande d'enregistrement par email: {}", request.getEmail());

        return userRepository.existsByEmail(request.getEmail())
                .flatMap(exists -> Boolean.TRUE.equals(exists)
                        ? Mono.error(new AuthException(ErrorCode.EMAIL_ALREADY_EXISTS))
                        : verificationCodeService.generateAndSendCode(
                                tempPhoneFor(request.getEmail()), request.getEmail(),
                                VerificationCodeType.REGISTRATION,
                                request.getFirstName(), null, null))
                // Comme pour l'inscription par telephone : `recordOtpSent`
                // retire, ce chemin comptait double.
                .map(envoi -> verificationResponseMapper.toSuccessResponse(
                        IVerificationCodeService.EnvoiDuCode.message(
                                envoi.courrielAccepte(), AppConstants.OTP_ENVOYE_PAR_COURRIEL),
                        AppConstants.VERIFICATION_CODE_EXPIRY_MINUTES));
    }

    @Override
    @Transactional
    public Mono<AuthResponse> verifyEmailRegister(EmailRegisterVerifyRequest request,
                                                  String ipAddress, String userAgent) {
        log.info("Vérification OTP et enregistrement par email: {}", request.getEmail());

        return userRepository.existsByEmail(request.getEmail())
                .flatMap(emailExists -> Boolean.TRUE.equals(emailExists)
                        ? Mono.<Boolean>error(new AuthException(ErrorCode.EMAIL_ALREADY_EXISTS))
                        : userRepository.existsByPhoneNumber(request.getPhoneNumber()))
                .flatMap(phoneExists -> Boolean.TRUE.equals(phoneExists)
                        ? Mono.<Void>error(new AuthException(ErrorCode.PHONE_ALREADY_EXISTS))
                        : verificationCodeService.validateCodeByEmail(
                                request.getEmail(), request.getOtp(), VerificationCodeType.REGISTRATION))
                .then(Mono.defer(() -> {
                    User user = User.builder()
                            .email(request.getEmail())
                            .firstName(request.getFirstName())
                            .lastName(request.getLastName())
                            .phoneNumber(request.getPhoneNumber())
                            .countryCode(request.getCountryCode())
                            .passwordHash(null)
                            .role(roleDUneInscription(null))
                            .isEmailVerified(true)
                            .isPhoneVerified(false)
                            .termsAcceptedAt(LocalDateTime.now())
                            .termsVersion(AppConstants.CGU_VERSION)
                            .registrationMethod(AppConstants.REGISTRATION_METHOD_EMAIL)
                            .build();

                    return motDePasseService.chiffrer(request.getPassword())
                            .map(empreinte -> {
                                user.setPasswordHash(empreinte);
                                return user;
                            })
                            .flatMap(userRepository::save);
                }))
                .flatMap(user -> publishUserCreatedEvent(user)
                        .then(authenticationLogService.logAuthenticationEvent(
                                user.getId(), user.getPhoneNumber(), EventType.REGISTER, Status.SUCCESS,
                                ipAddress, userAgent, null))
                        .doOnSuccess(unused -> log.info(
                                "Utilisateur enregistré avec succès: {}", user.getPhoneNumber()))
                        .then(generateAuthResponse(user, ipAddress, userAgent)));
    }

    /**
     * Numéro factice court (< 20 caractères) forçant l'envoi du code par email seul.
     */
    private String tempPhoneFor(String email) {
        return TEMP_PHONE_PREFIX + Math.abs(email.hashCode());
    }

    /**
     * Rôle attribué à l'inscription.
     *
     * <p><b>Aucun rôle d'administration ne peut être auto-attribué</b> : il est
     * rétrogradé en {@code USER}. Seul un administrateur existant peut conférer
     * {@code ADMIN}, et {@code SUPER_ADMIN} n'est accordé que par le seeder de
     * déploiement.
     *
     * <p>Le contrôle portait auparavant sur le seul {@code ADMIN}, nommé
     * explicitement. {@code SUPER_ADMIN} n'existait pas encore ; dès son ajout,
     * une inscription portant {@code role=SUPER_ADMIN} l'aurait obtenu. C'est le
     * défaut classique d'une liste tenue à la main : elle est exacte le jour où
     * on l'écrit.
     *
     * <p>La version suivante demandait « ce rôle est-il un rôle
     * d'administration ? ». C'était mieux, et encore insuffisant :
     * {@code estRoleDAdministration()} ne couvre que {@code ADMIN} et
     * {@code SUPER_ADMIN}. {@code MERCHANT}, {@code DRIVER}, {@code DELIVERY},
     * {@code PHARMACY}, {@code RESTAURANT}, {@code SUPERMARKET} et surtout
     * {@code DISPATCHER} étaient donc AUTO-ATTRIBUABLES : il suffisait
     * d'envoyer {@code "desiredRole":"DISPATCHER"} au corps de l'inscription.
     *
     * <p>Aucun service ne s'appuie sur ces rôles aujourd'hui — vérifié, et
     * c'est pourquoi ce n'était pas une faille ouverte. Mais le premier
     * {@code hasRole('DISPATCHER')} écrit quelque part l'aurait ouverte
     * rétroactivement à tous les comptes déjà créés, et personne n'aurait fait
     * le lien.
     *
     * <h2>La règle est donc inversée : liste BLANCHE</h2>
     *
     * Une inscription donne {@code USER}, et rien d'autre. Tout autre rôle se
     * donne par une administration ({@code POST /admin/users/.../roles}) ou se
     * gagne par un dossier validé — et dans ce dernier cas ce n'est même pas un
     * rôle : être professionnel, c'est avoir une boutique APPROUVEE, ce que
     * market-service sait seul.
     *
     * <p>Une liste blanche à une entrée ne peut pas se périmer : un rôle ajouté
     * demain n'y entre pas tout seul. C'est exactement ce que les deux versions
     * précédentes n'arrivaient pas à garantir.
     *
     * <p>{@code desiredRole} a été retiré des deux DTO d'inscription. Cette
     * méthode reste, et journalise en WARN, pour le cas d'un appel direct à
     * l'API qui porterait encore le champ.
     */
    private UserRole roleDUneInscription(UserRole roleDemande) {
        if (roleDemande == null || roleDemande == UserRole.USER) {
            return UserRole.USER;
        }
        // Journalise en WARN meme si aucun client n'envoie plus ce champ : si
        // la ligne apparait, quelqu'un appelle l'API directement.
        log.warn("Role {} demande a l'inscription : ignore, attribution de USER", roleDemande);
        return UserRole.USER;
    }

}
