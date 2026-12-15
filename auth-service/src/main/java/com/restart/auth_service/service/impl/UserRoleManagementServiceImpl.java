package com.restart.auth_service.service.impl;

import com.restart.auth_service.constants.AppConstants;
import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.dto.request.ReinitialiserMotDePasseRequest;
import com.restart.auth_service.dto.response.ReinitialisationMotDePasseResponse;
import com.restart.auth_service.dto.request.CreateUserWithRolesRequest;
import com.restart.auth_service.dto.request.UserCreationDTO;
import com.restart.auth_service.dto.response.UserWithRolesResponse;
import com.restart.auth_service.entities.User;
import com.restart.auth_service.entities.UserRoleAssignment;
import com.restart.auth_service.enums.UserRole;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.exception.ResourceAlreadyExistsException;
import com.restart.auth_service.exception.ResourceNotFoundException;
import com.restart.auth_service.mappers.UserRoleMapper;
import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.repository.UserRoleAssignmentRepository;
import com.restart.auth_service.service.IUserRoleManagementService;
import com.restart.auth_service.service.securite.JetonDefinitionMotDePasseRedis;
import com.restart.auth_service.service.IEventPublisher;
import com.restart.auth_service.event.UserCreatedEvent;
import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.IMessagerieSortante;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Gestion des rôles multiples d'un utilisateur, en réactif.
 *
 * <p><b>Feign conservé.</b> {@link UserServiceClient} reste un client Feign, comme
 * décidé pour ne pas toucher aux contrats inter-services. Feign étant bloquant, ses
 * appels sont isolés sur {@code Schedulers.boundedElastic()} : l'EventLoop Netty
 * n'est jamais retenu.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserRoleManagementServiceImpl implements IUserRoleManagementService {

    private final UserRepository userRepository;
    private final UserRoleAssignmentRepository roleAssignmentRepository;
    private final com.restart.auth_service.client.ClientAudit audit;
    private final com.restart.auth_service.service.IMotDePasseService motDePasseService;
    private final UserRoleMapper userRoleMapper;

    /**
     * L'envoi mono-canal direct (adresse ou numero + modele), par le meme chemin
     * que les alertes de securite — PAS le {@code DemandeDeNotification} Kafka,
     * qui resout le destinataire par sujet et exige qu'un compte existe deja dans
     * la boite de reception.
     */
    private final IMessagerieSortante messagerie;

    /** Le jeton a usage unique du lien de definition de mot de passe (invitation). */
    private final JetonDefinitionMotDePasseRedis jetonDefinitionMotDePasse;

    /**
     * Publie {@code user.created} apres la creation.
     *
     * <h3>Pourquoi c'etait LE trou des « comptes sans actions »</h3>
     *
     * user-service ne garde que l'identifiant du compte et provisionne son profil
     * applicatif en CONSOMMANT {@code user.created}. L'inscription normale publie
     * cet evenement ; cette creation administrative ne le faisait pas. Resultat :
     * un compte cree ici n'avait AUCUNE ligne cote user-service — donc aucun statut,
     * donc aucune action de moderation sur la ligne de l'ecran « Comptes et roles ».
     * Le commentaire « en double de l'evenement user.created » supposait un
     * evenement qui, sur ce chemin, n'etait jamais emis.
     */
    private final IEventPublisher eventPublisher;

    /**
     * Révocation des sessions ouvertes quand un administrateur réinitialise un
     * mot de passe : poser {@code must_change_password} bloque les connexions et
     * les renouvellements FUTURS, mais un jeton d'accès déjà émis vivrait encore
     * jusqu'à son échéance. On ferme donc les sessions au moment du reset.
     */
    private final com.restart.auth_service.service.IRefreshTokenService refreshTokenService;

    /** Longueur, en octets, du mot de passe aleatoire INUTILISABLE du mode invitation. */
    private static final int OCTETS_MOT_DE_PASSE_ALEATOIRE = 32;
    private static final SecureRandom ALEA = new SecureRandom();

    /**
     * Base de l'URL du lien de definition de mot de passe.
     *
     * <p>La MEME propriete que le lien « ce n'est pas moi »
     * ({@code app.securite-lien-base}, repli sur {@code app.frontend-url}) : les
     * deux liens visent le meme frontend, et la raison de la distinguer de
     * {@code frontend-url} est identique — voir {@code AlerteDeSecuriteServiceImpl}.
     */
    @Value("${app.securite-lien-base:${app.frontend-url}}")
    private String baseLienDefinition;

    /**
     * Durée de validité de l'invitation, en heures — LA MÊME que le jeton du lien
     * de définition de mot de passe ({@code JetonDefinitionMotDePasseRedis}).
     *
     * <p>Elle sert ici à poser {@code invitationExpiresAt = now + TTL} sur le
     * compte provisionné en mode invitation. La faire coïncider avec la validité
     * du jeton garantit que le marqueur de suppression et le lien expirent
     * ENSEMBLE : le compte devient supprimable exactement quand le lien cesse de
     * fonctionner. Défaut 48 h.
     */
    @Value("${compte.definir-mdp.validity-hours:48}")
    private long ttlInvitationHeures;

    /**
     * Refuse un role que l'API n'a pas le droit d'attribuer.
     *
     * <p>{@code SUPER_ADMIN} n'existe que par le seeder de deploiement. Sans ce
     * controle, un {@code ADMIN} compromis se promouvrait lui-meme : le pouvoir
     * de distribuer les roles inclurait celui de s'octroyer le plus eleve, et la
     * distinction entre les deux ne servirait plus a rien.
     *
     * @return le {@code Mono} d'erreur a renvoyer, ou {@code null} si le role
     *         est attribuable
     */
    private Mono<UserWithRolesResponse> refuserSiNonAttribuable(UserRole role, String cible) {
        if (role != null && !role.estAttribuableParApi()) {
            log.warn("Attribution du role {} refusee pour {} : non attribuable par l'API",
                    role, cible);
            return Mono.error(new IllegalArgumentException(
                    "Le role " + role + " ne peut etre accorde que par le seeder de deploiement"));
        }
        return null;
    }

    @Override
    @Transactional
    public Mono<UserWithRolesResponse> createUserWithRoles(CreateUserWithRolesRequest request) {
        log.info("Création d'un utilisateur avec rôles: email={}, roles={}",
                request.getEmail(), request.getRoles());

        if (request.getPrimaryRole() != null && !request.getRoles().contains(request.getPrimaryRole())) {
            return Mono.error(new IllegalArgumentException(AppConstants.USER_NOT_FOUND_MESSAGE));
        }

        // AU MOINS UN CONTACT. Le courriel n'est plus obligatoire : un compte peut
        // etre provisionne par telephone seul. Mais sans aucun contact, on ne
        // saurait ni envoyer l'identifiant (mode standard) ni le lien d'invitation
        // — le compte serait injoignable par la personne a qui il est destine.
        boolean aEmail = renseigne(request.getEmail());
        boolean aTelephone = renseigne(request.getPhoneNumber());
        if (!aEmail && !aTelephone) {
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }

        // LE CANAL D'ENVOI. Celui demande s'il est fourni, sinon le seul contact
        // present (courriel d'abord, sinon telephone). Il DOIT correspondre a un
        // contact reellement present : demander « SMS » sans numero enverrait le
        // message nulle part.
        String canal = canalDenvoi(request, aEmail, aTelephone);
        if (canal == null) {
            return Mono.error(new AuthException(ErrorCode.INVALID_REQUEST));
        }

        // LE MEME CONTROLE QUE addRoleToUser, qui manquait ici.
        //
        // Le commentaire de addRoleToUser dit qu'une regle verifiee a un seul
        // endroit est une regle qu'on contourne en ajoutant un second point
        // d'entree. C'est precisement ce qui s'etait produit : cette methode
        // est ce second point d'entree, et elle attribuait sans controle tous
        // les roles presents dans la requete.
        //
        // Un ADMIN pouvait donc creer un compte SUPER_ADMIN par
        // POST /auth-users avec roles: [SUPER_ADMIN], alors que la promotion
        // directe par POST /auth-users/{id}/roles/SUPER_ADMIN etait refusee.
        // Meme escalade de privilege, autre porte.
        for (UserRole role : request.getRoles()) {
            Mono<UserWithRolesResponse> refus = refuserSiNonAttribuable(role, request.getEmail());
            if (refus != null) {
                return refus;
            }
        }

        UserRole primaryRole = request.getPrimaryRole() != null
                ? request.getPrimaryRole()
                : request.getRoles().iterator().next();

        // LE MODE. Mot de passe fourni → STANDARD : le compte est actif tout de
        // suite. Absent → INVITATION : on hache un mot de passe aleatoire
        // INUTILISABLE (personne n'en connait le clair) pour que la colonne
        // porte une empreinte BCrypt valide, et la personne definira le sien par
        // le lien recu — ce qui verifiera aussi son contact.
        boolean modeStandard = renseigne(request.getPassword());

        return ensureRolesAvailable(request)
                // Le hachage est porte sur boundedElastic par
                // IMotDePasseService : 241 ms de BCrypt sur un EventLoop
                // Netty immobilisaient un thread de traitement par creation
                // de compte.
                .then(Mono.defer(() -> motDePasseService.chiffrer(
                        modeStandard ? request.getPassword() : motDePasseAleatoire())))
                .flatMap(empreinte -> userRepository.save(User.builder()
                        .email(request.getEmail())
                        .phoneNumber(request.getPhoneNumber())
                        .countryCode(request.getCountryCode())
                        .firstName(request.getFirstName())
                        .lastName(request.getLastName())
                        .passwordHash(empreinte)
                        .role(primaryRole)
                        .isPhoneVerified(false)
                        .isEmailVerified(false)
                        .isActive(true)
                        .isLocked(false)
                        .failedLoginAttempts(0)
                        // MARQUEUR DE SUPPRESSION AUTOMATIQUE. En mode invitation
                        // uniquement, l'echeance du lien : passee celle-ci sans
                        // que la personne ait defini son mot de passe, le
                        // planificateur supprimera le compte. En mode standard,
                        // null : un compte normal n'est JAMAIS balaye.
                        .invitationExpiresAt(modeStandard
                                ? null
                                : LocalDateTime.now().plusHours(ttlInvitationHeures))
                        .build()))
                .doOnSuccess(user -> log.info(
                        "Utilisateur créé avec succès dans auth-service: userId={}", user.getId()))
                .flatMap(user -> Flux.fromIterable(request.getRoles())
                        .concatMap(role -> roleAssignmentRepository.save(
                                        assignment(user.getId(), request.getEmail(),
                                                request.getPhoneNumber(), role, role.equals(primaryRole)))
                                .doOnSuccess(saved -> log.info("Rôle {} affecté à l'utilisateur {}",
                                        role.name(), user.getId())))
                        // La synchronisation Feign vers user-service a ete
                        // retiree : elle recopiait courriel, numero, nom et
                        // roles dans un service qui n'a aucune raison de les
                        // conserver. user-service ne garde que l'identifiant du
                        // compte et lit le reste a la demande, par UserMapper.
                        //
                        // Les roles restent donc detenus ICI, et voyagent dans
                        // le jeton.
                        //
                        // `.then()` sans argument est necessaire : la chaine est
                        // un Flux d'affectations, et `thenReturn` n'existe que
                        // sur Mono. C'est `.then(sync(...))` qui assurait
                        // jusqu'ici la bascule Flux -> Mono.
                        .then()
                        // PUBLICATION user.created : SEULEMENT en mode standard.
                        //
                        // Un compte invitation n'est pas encore un compte reel :
                        // tant que la personne n'a pas defini son mot de passe, il
                        // peut etre SUPPRIME par le planificateur a l'expiration du
                        // lien. Publier user.created ici provisionnerait un profil
                        // cote user-service que la suppression rendrait ORPHELIN.
                        // La publication est donc differee a la completion de
                        // l'invitation (DefinitionMotDePasseController) : le compte
                        // devient reel, et user-service provisionne enfin son profil.
                        //
                        // En mode standard, le compte est actif immediatement :
                        // on publie comme avant.
                        .then(modeStandard
                                ? publierUtilisateurCree(user)
                                : Mono.<Void>empty())
                        // ENVOI mono-canal, APRES la creation et les roles, et
                        // BEST-EFFORT : le compte existe deja, une panne de
                        // notification ne doit pas le faire paraitre non cree.
                        .then(envoyerIdentifiants(user, canal, modeStandard))
                        .thenReturn(userRoleMapper.toUserWithRolesResponse(
                                user, request.getRoles(), primaryRole)));
    }

    /** Un champ renseigne : non nul et non vide une fois les blancs retires. */
    private static boolean renseigne(String valeur) {
        return valeur != null && !valeur.isBlank();
    }

    /**
     * Publie {@code user.created} pour que user-service provisionne le profil
     * applicatif du compte. Miroir de {@code AuthServiceImpl.publishUserCreatedEvent}.
     *
     * <p>Best-effort : le compte est deja cree. La publication est isolee sur
     * boundedElastic (le producteur Kafka reste non bloquant sur l'EventLoop), et
     * une panne de bus est journalisee sans faire echouer la creation.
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
                .doOnSuccess(ignore -> log.info("Événement UserCreated publié pour: {}", user.getId()))
                .onErrorResume(erreur -> {
                    log.error("Publication de l'événement UserCreated échouée pour {} : {}",
                            user.getId(), erreur.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then();
    }

    @Override
    public Mono<Long> reprovisionnerProfils() {
        log.warn("Re-provisionnement des profils : republication de user.created pour les comptes réels");
        return userRepository.findAll()
                // On EXCLUT les invitations non honorées : leur profil ne doit
                // naître qu'à la complétion (sinon un profil orphelin survivrait à
                // la suppression automatique du compte à l'expiration du lien).
                .filter(user -> user.getInvitationExpiresAt() == null)
                // concatMap : republication sérialisée, un compte à la fois, pour
                // garder un journal lisible et ne pas saturer le bus. Idempotent
                // côté user-service (existsByAuthUserId).
                .concatMap(user -> publierUtilisateurCree(user).thenReturn(user.getId()))
                .count()
                .doOnSuccess(total -> log.warn(
                        "Re-provisionnement terminé : {} événement(s) user.created republié(s)", total));
    }

    /**
     * Le canal d'envoi, ou {@code null} s'il ne correspond a aucun contact present.
     *
     * <p>{@code canalEnvoi} demande s'il est fourni ; sinon le courriel s'il
     * existe, sinon le SMS. Un canal demande qui n'a pas son contact
     * (« SMS » sans numero, « EMAIL » sans adresse) rend {@code null} : mieux vaut
     * un refus clair qu'un message expedie nulle part.
     */
    private static String canalDenvoi(CreateUserWithRolesRequest request,
                                      boolean aEmail, boolean aTelephone) {
        String demande = request.getCanalEnvoi();
        if (demande == null || demande.isBlank()) {
            return aEmail ? AppConstants.CANAL_EMAIL : AppConstants.CANAL_SMS;
        }
        if (AppConstants.CANAL_EMAIL.equals(demande)) {
            return aEmail ? AppConstants.CANAL_EMAIL : null;
        }
        if (AppConstants.CANAL_SMS.equals(demande)) {
            return aTelephone ? AppConstants.CANAL_SMS : null;
        }
        return null;
    }

    /**
     * Un mot de passe aleatoire dont PERSONNE ne connait le clair.
     *
     * <p>Mode invitation : la colonne {@code password_hash} est obligatoire et
     * doit porter une empreinte BCrypt valide, mais aucun mot de passe ne doit
     * ouvrir le compte tant que la personne n'a pas defini le sien par le lien.
     * 32 octets de {@link SecureRandom} y pourvoient : l'empreinte est valide, et
     * le clair n'est ecrit nulle part ni transmis a quiconque.
     */
    private static String motDePasseAleatoire() {
        byte[] octets = new byte[OCTETS_MOT_DE_PASSE_ALEATOIRE];
        ALEA.nextBytes(octets);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(octets);
    }

    /**
     * Envoie l'identifiant (standard) ou le lien de definition (invitation) sur
     * LE canal choisi, en best-effort.
     *
     * <h3>Best-effort, et compte deja cree</h3>
     *
     * Le compte et ses roles sont enregistres avant cet appel. Une panne de
     * notification-service, de Redis (fabrique du jeton), ou un modele manquant
     * ne doivent donc pas faire echouer la creation : l'erreur est journalisee —
     * son TYPE, jamais la coordonnee — et avalee. L'administrateur voit le compte
     * cree et peut relancer l'envoi.
     */
    private Mono<Void> envoyerIdentifiants(User user, String canal, boolean modeStandard) {
        CanalDeNotification canalNotif = AppConstants.CANAL_SMS.equals(canal)
                ? CanalDeNotification.SMS
                : CanalDeNotification.COURRIEL;
        // L'identifiant de connexion EST la coordonnee du canal choisi.
        String destinataire = AppConstants.CANAL_SMS.equals(canal)
                ? user.getPhoneNumber()
                : user.getEmail();

        Mono<Boolean> envoi = modeStandard
                ? messagerie.envoyer(IMessagerieSortante.Demande.critique(
                        canalNotif, destinataire, AppConstants.MODELE_COMPTE_BIENVENUE,
                        Map.of(AppConstants.VARIABLE_PRENOM, texte(user.getFirstName()),
                                AppConstants.VARIABLE_IDENTIFIANT, texte(destinataire))))
                // Invitation : fabriquer le jeton, composer le lien, puis envoyer.
                : jetonDefinitionMotDePasse.creer(
                                new JetonDefinitionMotDePasseRedis.Charge(user.getId(), canal))
                        .flatMap(jeton -> messagerie.envoyer(IMessagerieSortante.Demande.critique(
                                canalNotif, destinataire,
                                AppConstants.MODELE_COMPTE_DEFINIR_MOT_DE_PASSE,
                                Map.of(AppConstants.VARIABLE_PRENOM, texte(user.getFirstName()),
                                        AppConstants.VARIABLE_LIEN, lienDefinition(jeton)))));

        return envoi
                .doOnNext(remis -> {
                    if (!Boolean.TRUE.equals(remis)) {
                        log.warn("Message d'identifiants non remis pour {} (canal {}, mode {})",
                                user.getId(), canal, modeStandard ? "standard" : "invitation");
                    }
                })
                .onErrorResume(erreur -> {
                    log.error("Envoi du message d'identifiants echoue pour {} (canal {}) : {} — "
                                    + "le compte reste cree",
                            user.getId(), canal, erreur.getClass().getSimpleName());
                    return Mono.just(false);
                })
                .then();
    }

    /** Le lien public « definir mon mot de passe », jeton compris. */
    private String lienDefinition(String jeton) {
        return baseLienDefinition + AppConstants.CHEMIN_FRONT_DEFINIR_MDP + "?token="
                + URLEncoder.encode(jeton, StandardCharsets.UTF_8);
    }

    /** Jamais {@code null} dans un modele : une variable absente vaut la chaine vide. */
    private static String texte(String valeur) {
        return valeur == null ? "" : valeur;
    }

    /**
     * Réinitialisation du mot de passe d'un utilisateur par un administrateur.
     *
     * <p>Mode {@code GENERE} : un mot de passe temporaire LISIBLE est tiré et livré
     * sur le canal. Mode {@code FOURNI} : l'admin impose le mot de passe (déjà
     * validé par le DTO). Le compte est déverrouillé (comme un reset), pour que le
     * nouveau mot de passe fonctionne aussitôt. Refusé sur un {@code SUPER_ADMIN}.
     *
     * <p><b>Avec canal : on LIVRE d'abord, on APPLIQUE ensuite.</b> Si la remise
     * échoue, le mot de passe n'est pas changé — sinon l'utilisateur serait
     * verrouillé hors de son compte avec un secret qu'il n'a jamais reçu. Le clair
     * n'est jamais renvoyé dans la réponse.
     */
    @Override
    public Mono<ReinitialisationMotDePasseResponse> reinitialiserMotDePasse(
            String userId, ReinitialiserMotDePasseRequest request) {
        final boolean fourni = "FOURNI".equals(request.getMode());
        if (fourni && !renseigne(request.getMotDePasse())) {
            return Mono.error(new IllegalArgumentException(
                    "Le mot de passe est obligatoire en mode FOURNI."));
        }
        final String canal = request.getCanalEnvoi();
        if (!fourni && !renseigne(canal)) {
            return Mono.error(new IllegalArgumentException(
                    "Le canal d'envoi (EMAIL ou SMS) est obligatoire pour un mot de passe généré."));
        }
        final String nouveau = fourni ? request.getMotDePasse() : motDePasseTemporaireLisible();

        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Utilisateur non trouvé")))
                .flatMap(user -> {
                    if (UserRole.SUPER_ADMIN.equals(user.getRole())) {
                        return Mono.<ReinitialisationMotDePasseResponse>error(
                                new AuthException(ErrorCode.SUPER_ADMIN_PROTEGE));
                    }
                    // Sans canal (mode FOURNI uniquement) : on applique directement,
                    // l'administrateur communiquera le mot de passe lui-même.
                    if (!renseigne(canal)) {
                        return appliquer(user, nouveau).thenReturn(
                                ReinitialisationMotDePasseResponse.builder()
                                        .envoye(false).canal(null)
                                        .message("Mot de passe réinitialisé. Communiquez-le vous-même "
                                                + "à l'utilisateur ; il devra le changer rapidement.")
                                        .build());
                    }
                    // Avec canal : livrer AVANT d'appliquer (voir javadoc).
                    return livrer(user, canal, nouveau).flatMap(remis -> {
                        if (!Boolean.TRUE.equals(remis)) {
                            return Mono.just(ReinitialisationMotDePasseResponse.builder()
                                    .envoye(false).canal(canal)
                                    .message("Le message n'a pas pu être remis : mot de passe INCHANGÉ. "
                                            + "Réessayez ou saisissez un mot de passe vous-même.")
                                    .build());
                        }
                        return appliquer(user, nouveau).thenReturn(
                                ReinitialisationMotDePasseResponse.builder()
                                        .envoye(true).canal(canal)
                                        .message("Nouveau mot de passe envoyé par " + canal
                                                + ". L'utilisateur devra le changer rapidement.")
                                        .build());
                    });
                });
    }

    @Override
    public Mono<Long> forcerChangementMotDePassePourTous() {
        log.warn("RÉPONSE FUITE : forçage du changement de mot de passe pour TOUS "
                + "les comptes (sauf SUPER_ADMIN) + révocation de toutes les sessions");
        return userRepository.forcerChangementMotDePassePourTous()
                .flatMap(comptes -> refreshTokenService.revoquerToutesLesSessions()
                        .doOnNext(sessions -> log.warn(
                                "Réponse fuite appliquée : {} comptes forcés, {} sessions révoquées",
                                comptes, sessions))
                        .thenReturn(comptes));
    }

    /** Applique le nouveau mot de passe et déverrouille le compte (comme un reset). */
    private Mono<Void> appliquer(com.restart.auth_service.entities.User user, String motDePasseEnClair) {
        return motDePasseService.chiffrer(motDePasseEnClair).flatMap(empreinte -> {
            user.setPasswordHash(empreinte);
            // Mot de passe posé par un administrateur : temporaire par nature.
            // On impose son changement à la prochaine connexion — ce que les
            // messages de réponse promettent déjà (« devra le changer »).
            user.setMustChangePassword(true);
            user.setFailedLoginAttempts(0);
            user.setIsLocked(false);
            user.setLockedUntil(null);
            // Sessions fermées : un jeton d'accès déjà émis ne doit pas survivre
            // à une réinitialisation administrative (compte potentiellement
            // compromis). must_change bloque le FUTUR ; ceci coupe le PRÉSENT.
            return userRepository.save(user)
                    .flatMap(enregistre -> refreshTokenService.revokeAllUserTokens(enregistre)
                            .thenReturn(enregistre));
        }).then();
    }

    /**
     * Livre le nouveau mot de passe sur le canal choisi. Rend {@code false} si le
     * contact du canal est absent ou si la remise échoue — sans lever, pour que
     * l'appelant décide alors de NE PAS changer le mot de passe.
     */
    private Mono<Boolean> livrer(com.restart.auth_service.entities.User user, String canal,
                                 String motDePasseEnClair) {
        boolean sms = AppConstants.CANAL_SMS.equals(canal);
        String destinataire = sms ? user.getPhoneNumber() : user.getEmail();
        if (!renseigne(destinataire)) {
            log.warn("Réinitialisation : aucune coordonnée {} pour {}", canal, user.getId());
            return Mono.just(false);
        }
        CanalDeNotification canalNotif = sms ? CanalDeNotification.SMS : CanalDeNotification.COURRIEL;
        return messagerie.envoyer(IMessagerieSortante.Demande.critique(
                        canalNotif, destinataire,
                        AppConstants.MODELE_COMPTE_MOT_DE_PASSE_REINITIALISE,
                        Map.of(AppConstants.VARIABLE_PRENOM, texte(user.getFirstName()),
                                AppConstants.VARIABLE_IDENTIFIANT, texte(destinataire),
                                AppConstants.VARIABLE_MOT_DE_PASSE, motDePasseEnClair)))
                .onErrorResume(erreur -> {
                    log.error("Réinitialisation : envoi échoué pour {} (canal {}) : {}",
                            user.getId(), canal, erreur.getClass().getSimpleName());
                    return Mono.just(false);
                });
    }

    /**
     * Un mot de passe temporaire LISIBLE : sans caractères ambigus (ni I/O/l/o, ni
     * 0/1), mais conforme à la politique (au moins une majuscule, une minuscule, un
     * chiffre ; longueur 10). « Pas complexe » à relire et à saisir, le temps que
     * l'utilisateur le change.
     */
    private static String motDePasseTemporaireLisible() {
        final String maj = "ABCDEFGHJKLMNPQRSTUVWXYZ";
        final String min = "abcdefghijkmnpqrstuvwxyz";
        final String chiffres = "23456789";
        final String tous = maj + min + chiffres;
        final int longueur = 10;
        char[] c = new char[longueur];
        // Au moins un de chaque classe exigée par la politique.
        c[0] = maj.charAt(ALEA.nextInt(maj.length()));
        c[1] = min.charAt(ALEA.nextInt(min.length()));
        c[2] = chiffres.charAt(ALEA.nextInt(chiffres.length()));
        for (int i = 3; i < longueur; i++) {
            c[i] = tous.charAt(ALEA.nextInt(tous.length()));
        }
        // Mélange de Fisher–Yates : ne pas figer la position des trois garantis.
        for (int i = longueur - 1; i > 0; i--) {
            int j = ALEA.nextInt(i + 1);
            char t = c[i];
            c[i] = c[j];
            c[j] = t;
        }
        return new String(c);
    }

    /**
     * Vérifie qu'aucun couple (email, rôle) ou (téléphone, rôle) demandé n'existe déjà.
     */
    private Mono<Void> ensureRolesAvailable(CreateUserWithRolesRequest request) {
        return Flux.fromIterable(request.getRoles())
                .concatMap(role -> roleAssignmentRepository
                        .existsByEmailAndRole(request.getEmail(), role)
                        .flatMap(emailTaken -> {
                            if (Boolean.TRUE.equals(emailTaken)) {
                                return Mono.error(new ResourceAlreadyExistsException(String.format(
                                        "Un utilisateur avec l'email %s et le rôle %s existe déjà",
                                        request.getEmail(), role.name())));
                            }
                            if (request.getPhoneNumber() == null) {
                                return Mono.empty();
                            }
                            return roleAssignmentRepository
                                    .existsByPhoneNumberAndRole(request.getPhoneNumber(), role)
                                    .flatMap(phoneTaken -> Boolean.TRUE.equals(phoneTaken)
                                            ? Mono.error(new ResourceAlreadyExistsException(String.format(
                                                    "Un utilisateur avec le téléphone %s et le rôle %s existe déjà",
                                                    request.getPhoneNumber(), role.name())))
                                            : Mono.empty());
                        }))
                .then();
    }

    private UserRoleAssignment assignment(String userId, String email, String phoneNumber,
                                          UserRole role, boolean primary) {
        return UserRoleAssignment.builder()
                .userId(userId)
                .email(email)
                .phoneNumber(phoneNumber)
                .role(role)
                .isPrimary(primary)
                .isActive(true)
                .assignedAt(LocalDateTime.now())
                .build();
    }

    @Override
    @Transactional
    public Mono<UserWithRolesResponse> addRoleToUser(String userId, UserRole role) {
        // SUPER_ADMIN n'est jamais attribuable par l'API. Sans ce controle, un
        // ADMIN compromis se promouvrait lui-meme : le pouvoir de distribuer les
        // roles inclurait celui de s'octroyer le plus eleve, et la distinction
        // entre les deux ne servirait plus a rien.
        //
        // Le controle est ici, dans le service, et non seulement dans une
        // annotation du controleur : une regle verifiee a un seul endroit est
        // une regle qu'on contourne en ajoutant un second point d'entree.
        Mono<UserWithRolesResponse> refus = refuserSiNonAttribuable(role, userId);
        if (refus != null) {
            return refus;
        }

        log.info("Ajout du rôle {} à l'utilisateur {}", role.name(), userId);

        return requireUser(userId)
                .flatMap(user -> roleAssignmentRepository.existsByEmailAndRole(user.getEmail(), role)
                        .flatMap(exists -> Boolean.TRUE.equals(exists)
                                ? Mono.<UserRoleAssignment>error(new ResourceAlreadyExistsException(
                                        String.format("L'utilisateur possède déjà le rôle %s", role.name())))
                                : roleAssignmentRepository.save(assignment(
                                        userId, user.getEmail(), user.getPhoneNumber(), role, false)))
                        .doOnSuccess(saved -> log.info("Rôle {} ajouté avec succès à l'utilisateur {}",
                                role.name(), userId))
                        .then(activeRoles(userId))
                        .flatMap(roles -> syncRoleUpdateWithUserService(userId, roles)
                                .thenReturn(userRoleMapper.toUserWithRolesResponse(
                                        user, roles, user.getRole()))))
                .flatMap(reponse -> auditerRole(userId, "Ajout du rôle " + role.name())
                        .thenReturn(reponse));
    }

    @Override
    @Transactional
    public Mono<UserWithRolesResponse> removeRoleFromUser(String userId, UserRole role) {
        log.info("Suppression du rôle {} de l'utilisateur {}", role.name(), userId);

        return requireUser(userId)
                .flatMap(user -> roleAssignmentRepository
                        .findActiveByEmailAndRole(user.getEmail(), role.name())
                        .switchIfEmpty(Mono.error(new ResourceNotFoundException(
                                String.format("Rôle %s non trouvé pour l'utilisateur", role.name()))))
                        .flatMap(assignment -> roleAssignmentRepository.findActiveRolesByUserId(userId)
                                .count()
                                .flatMap(activeCount -> {
                                    // Un utilisateur doit toujours conserver au moins un rôle,
                                    // et son rôle principal ne peut pas être retiré directement.
                                    if (activeCount == 1) {
                                        return Mono.error(new IllegalArgumentException(
                                                "Impossible de supprimer le dernier rôle de l'utilisateur"));
                                    }
                                    if (Boolean.TRUE.equals(assignment.getIsPrimary())) {
                                        return Mono.error(new IllegalArgumentException(
                                                "Impossible de supprimer le rôle principal. "
                                                        + "Changez d'abord le rôle principal."));
                                    }
                                    assignment.setIsActive(false);
                                    return roleAssignmentRepository.save(assignment);
                                }))
                        .doOnSuccess(saved -> log.info("Rôle {} supprimé avec succès de l'utilisateur {}",
                                role.name(), userId))
                        .then(activeRoles(userId))
                        .flatMap(roles -> syncRoleUpdateWithUserService(userId, roles)
                                .thenReturn(userRoleMapper.toUserWithRolesResponse(
                                        user, roles, user.getRole()))))
                .flatMap(reponse -> auditerRole(userId, "Retrait du rôle " + role.name())
                        .thenReturn(reponse));
    }

    @Override
    @Transactional(readOnly = true)
    public Mono<UserWithRolesResponse> getUserWithRoles(String userId) {
        return requireUser(userId)
                .flatMap(user -> activeRoles(userId)
                        .map(roles -> userRoleMapper.toUserWithRolesResponse(user, roles, user.getRole())));
    }

    @Override
    @Transactional(readOnly = true)
    public Flux<UserWithRolesResponse> getUsersByRole(UserRole role) {
        return roleAssignmentRepository.findAll()
                .filter(a -> a.getRole().equals(role) && Boolean.TRUE.equals(a.getIsActive()))
                .concatMap(assignment -> userRepository.findById(assignment.getUserId())
                        .flatMap(user -> activeRoles(user.getId())
                                .map(roles -> userRoleMapper.toUserWithRolesResponse(
                                        user, roles, user.getRole()))));
    }

    @Override
    @Transactional(readOnly = true)
    public Flux<UserWithRolesResponse> rechercherComptes(String terme, UserRole role) {
        // Le motif ILIKE est construit ICI, pas dans la requête : le dépôt reçoit
        // une valeur déjà encadrée de « % » et n'a aucune règle de recherche à
        // connaître. Un terme nul devient « %% », qui retourne tout — c'est la
        // première page de l'écran d'administration, triée par dernière
        // connexion. LIMIT 50 borne le coût d'un « %% » sur une grande table.
        String motif = "%" + (terme == null ? "" : terme.trim()) + "%";
        return userRepository.rechercherParIdentite(motif, 50, 0)
                .concatMap(user -> activeRoles(user.getId())
                        .map(roles -> userRoleMapper.toUserWithRolesResponse(
                                user, roles, user.getRole())))
                // Le filtre de rôle s'applique APRÈS l'enrichissement, car un
                // compte peut porter plusieurs rôles : on le garde si le rôle
                // demandé figure parmi ses rôles actifs OU est son rôle
                // principal. Comparer au seul rôle principal manquerait un
                // vendeur qui est aussi modérateur.
                .filter(reponse -> role == null
                        || role.equals(reponse.getPrimaryRole())
                        || (reponse.getRoles() != null && reponse.getRoles().contains(role)));
    }

    @Override
    @Transactional
    public Mono<UserWithRolesResponse> changePrimaryRole(String userId, UserRole newPrimaryRole) {
        log.info("Changement du rôle principal de l'utilisateur {} vers {}", userId, newPrimaryRole.name());

        return requireUser(userId)
                .flatMap(user -> roleAssignmentRepository
                        .findActiveByEmailAndRole(user.getEmail(), newPrimaryRole.name())
                        .switchIfEmpty(Mono.error(new ResourceNotFoundException(String.format(
                                "L'utilisateur ne possède pas le rôle %s", newPrimaryRole.name()))))
                        .thenMany(roleAssignmentRepository.findActiveRolesByUserId(userId))
                        .concatMap(assignment -> {
                            assignment.setIsPrimary(assignment.getRole().equals(newPrimaryRole));
                            return roleAssignmentRepository.save(assignment);
                        })
                        .map(UserRoleAssignment::getRole)
                        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet<UserRole>::new))
                        .flatMap(roles -> {
                            user.setRole(newPrimaryRole);
                            return userRepository.save(user)
                                    .doOnSuccess(saved -> log.info(
                                            "Rôle principal changé avec succès pour l'utilisateur {}", userId))
                                    .then(syncRoleUpdateWithUserService(userId, roles))
                                    .thenReturn(userRoleMapper.toUserWithRolesResponse(
                                            user, roles, newPrimaryRole));
                        }));
    }

    private Mono<User> requireUser(String userId) {
        return userRepository.findById(userId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException(
                        String.format(AppConstants.USER_NOT_FOUND_MESSAGE, userId))));
    }

    private Mono<Set<UserRole>> activeRoles(String userId) {
        return roleAssignmentRepository.findActiveRolesByUserId(userId)
                .map(UserRoleAssignment::getRole)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet<UserRole>::new));
    }

    // `syncWithUserService` a ete supprimee : elle recopiait courriel, numero,
    // nom, role et roles multiples dans user-service par un appel Feign.
    //
    // Deux raisons de la retirer, pas une. D'abord elle n'etait appelee par
    // personne. Ensuite ce qu'elle faisait est exactement ce qu'il ne faut pas
    // faire : recopier une identite que CE service detient dans un autre, qui
    // n'a aucune raison de la conserver. user-service lit ces champs a la
    // demande, par `UserMapper`, et ne garde que l'identifiant.

    /**
     * Point d'extension : la propagation des rôles vers user-service n'est pas
     * encore implémentée côté client Feign (l'endpoint n'existe pas).
     */
    /** Consigne un changement de rôle au journal d'audit (adminId = auteur courant). */
    private Mono<Void> auditerRole(String userId, String details) {
        return org.springframework.security.core.context.ReactiveSecurityContextHolder.getContext()
                .map(contexte -> contexte.getAuthentication().getName())
                .defaultIfEmpty("inconnu")
                .flatMap(adminId -> audit.consignerRole(adminId, userId, details));
    }

    private Mono<Void> syncRoleUpdateWithUserService(String userId, Set<UserRole> roles) {
        log.info("Synchronisation des rôles avec user-service pour userId={} ({} rôles)",
                userId, roles.size());
        return Mono.empty();
    }

}
