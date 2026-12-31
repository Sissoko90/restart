package com.restart.auth_service.export;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.restart.auth_service.config.ExportProperties;
import com.restart.auth_service.dto.response.EtatExportResponse;
import com.restart.auth_service.entities.ExportPart;
import com.restart.auth_service.entities.ExportRequest;
import com.restart.auth_service.repository.ExportPartRepository;
import com.restart.auth_service.repository.ExportRequestRepository;
import com.restart.auth_service.repository.UserRepository;
import com.restart.auth_service.constants.ErrorCode;
import com.restart.auth_service.dto.ContexteDeSecurite;
import com.restart.auth_service.entities.User;
import com.restart.auth_service.exception.AuthException;
import com.restart.auth_service.service.IAccountExportService;
import com.restart.auth_service.service.IAlerteDeSecuriteService;
import com.restart.auth_service.service.ISecondFacteurService;
import com.restart.auth_service.service.securite.CachePolitiqueAuth;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Assemble l'export des données personnelles d'une personne.
 *
 * <h2>Pourquoi l'assemblage est détaché de la requête</h2>
 *
 * La requête HTTP n'attend pas la fin de la collecte : elle enregistre la
 * demande et rend 202 avec un identifiant. L'assemblage — tirer un fragment de
 * chaque service, sérialiser, déposer l'archive — tourne ensuite en arrière-plan
 * sur {@code boundedElastic}. La personne interroge l'état jusqu'à PRET. C'est le
 * pendant du droit à l'effacement, qui publie puis rend la main de la même façon.
 *
 * <h2>Un service qui ne répond pas ne fait pas échouer l'export</h2>
 *
 * Chaque fragment est collecté indépendamment. Un service injoignable devient
 * une part {@code ECHEC} au registre et une entrée dans {@code
 * servicesIndisponibles} de l'archive — jamais un export vide. L'honnêteté prime
 * : l'archive dit ce qui manque, au lieu de l'omettre en silence.
 *
 * <h2>Le fan-out est en pull HTTP, pas en événement</h2>
 *
 * L'effacement diffuse un événement et agrège des accusés : il n'a besoin de
 * rapatrier aucune donnée. L'export, lui, doit <b>ramener</b> des charges utiles
 * et les assembler dans un ordre déterminé — un appel synchrone réactif, borné
 * par un délai, le fait plus simplement qu'une collecte événementielle
 * éventuelle.
 */
@Service
@Slf4j
public class AccountExportService implements IAccountExportService {

    /** Le nom sous lequel les données propres à auth figurent dans l'archive. */
    private static final String SERVICE_LOCAL = "auth-service";

    private final ExportRequestRepository requetes;
    private final ExportPartRepository parties;
    private final ExportProperties proprietes;
    private final ClientSourceExport clientSource;
    private final ClientArchiveMedia clientArchive;
    private final UserRepository userRepository;
    private final ObjectMapper mapper;
    private final CachePolitiqueAuth cachePolitique;
    private final ISecondFacteurService secondFacteurService;
    private final IAlerteDeSecuriteService alertes;

    public AccountExportService(ExportRequestRepository requetes,
                                ExportPartRepository parties,
                                ExportProperties proprietes,
                                ClientSourceExport clientSource,
                                ClientArchiveMedia clientArchive,
                                UserRepository userRepository,
                                ObjectMapper mapper,
                                CachePolitiqueAuth cachePolitique,
                                ISecondFacteurService secondFacteurService,
                                IAlerteDeSecuriteService alertes) {
        this.requetes = requetes;
        this.parties = parties;
        this.proprietes = proprietes;
        this.clientSource = clientSource;
        this.clientArchive = clientArchive;
        this.userRepository = userRepository;
        this.mapper = mapper;
        this.cachePolitique = cachePolitique;
        this.secondFacteurService = secondFacteurService;
        this.alertes = alertes;
    }

    @Override
    public Mono<UUID> demanderExport(String subjectId, String requestedBy, String code,
                                     ContexteDeSecurite contexte) {
        // (c) Drapeau de politique : un admin peut suspendre le libre-service.
        //     Repli true (droit d'accès RGPD) porté par CachePolitiqueAuth.
        if (!cachePolitique.exportLibreServiceAutorise()) {
            return Mono.error(new AuthException(ErrorCode.EXPORT_LIBRE_SERVICE_PROTEGE));
        }
        return userRepository.findById(subjectId)
                .switchIfEmpty(Mono.error(new AuthException(ErrorCode.USER_NOT_FOUND)))
                // (a) Step-up : si le compte a un TOTP actif, exiger un code frais.
                //     Sinon on ne peut imposer un facteur absent sans priver la
                //     personne de son droit d'accès — la notif (b) couvre ce cas.
                .flatMap(user -> stepUpSiNecessaire(user, code, contexte)
                        // (d) Doublon : une seule demande EN_COURS à la fois. Si une
                        //     existe, renvoyer son identifiant (idempotent) sans
                        //     relancer d'assemblage ni renotifier.
                        .then(requetes.findBySubjectIdAndStatut(subjectId, StatutExport.EN_COURS)
                                .next()
                                .map(existante -> UUID.fromString(existante.getId()))
                                .switchIfEmpty(creerEtLancer(user, subjectId, requestedBy, contexte))));
    }

    /**
     * Impose le second facteur UNIQUEMENT si le compte a un TOTP actif.
     * {@code confirmerPourUneOperation} gère déjà le code absent (AUTH_1009) et le
     * code faux (AUTH_1001), avec comptage anti-force-brute.
     */
    private Mono<Void> stepUpSiNecessaire(User user, String code, ContexteDeSecurite contexte) {
        String ip = contexte == null ? null : contexte.getIpAddress();
        return secondFacteurService.etatDeuxFacteurs(user)
                .flatMap(etat -> etat.isTotpActif()
                        ? secondFacteurService.confirmerPourUneOperation(user, code, ip)
                        : Mono.empty());
    }

    /** Crée la demande, prévient le titulaire, lance l'assemblage détaché. */
    private Mono<UUID> creerEtLancer(User user, String subjectId, String requestedBy,
                                     ContexteDeSecurite contexte) {
        UUID requestId = UUID.randomUUID();

        ExportRequest request = new ExportRequest();
        request.setId(requestId.toString());
        request.setSubjectId(subjectId);
        request.setRequestedAt(LocalDateTime.now());
        request.setRequestedBy(requestedBy);
        request.setStatut(StatutExport.EN_COURS);

        return requetes.save(request)
                // (b) Prévenir que l'export a été DEMANDÉ (best-effort, n'échoue jamais).
                .flatMap(saved -> alertes.exportDemande(user, contexte)
                        .onErrorResume(e -> Mono.empty()).thenReturn(saved))
                // Détaché : l'assemblage ne retient pas la réponse HTTP. Il gère ses
                // propres erreurs (marquerEchec) ; le log ici n'est qu'un dernier filet.
                .doOnSuccess(saved -> assembler(requestId.toString(), subjectId)
                        .subscribeOn(Schedulers.boundedElastic())
                        .subscribe(
                                null,
                                e -> log.error("Assemblage de l'export {} interrompu : {}",
                                        requestId, e.toString())))
                .thenReturn(requestId);
    }

    /**
     * Collecte tous les fragments, enregistre la preuve, dépose l'archive.
     */
    private Mono<Void> assembler(String requestId, String subjectId) {
        Mono<Fragment> locale = exportLocal(subjectId)
                .map(json -> Fragment.collecte(SERVICE_LOCAL, json, tailleDe(json)))
                .onErrorResume(e -> Mono.just(Fragment.echec(SERVICE_LOCAL, e)));

        Flux<Fragment> distants = Flux.fromIterable(proprietes.getSources())
                .flatMap(src -> clientSource.collecter(src.getUrl(), subjectId)
                        .map(json -> Fragment.collecte(src.getName(), json, tailleDe(json)))
                        .onErrorResume(e -> Mono.just(Fragment.echec(src.getName(), e))));

        return Flux.concat(locale, distants)
                .collectList()
                .flatMap(fragments -> enregistrerParties(requestId, fragments)
                        .then(Mono.fromCallable(() -> serialiser(subjectId, fragments)))
                        .flatMap(octets -> clientArchive.televerser(subjectId, octets))
                        .flatMap(chemin -> marquerPret(requestId, chemin)))
                .onErrorResume(e -> marquerEchec(requestId, e))
                .then();
    }

    /** Données personnelles détenues par auth-service lui-même. */
    private Mono<JsonNode> exportLocal(String subjectId) {
        return userRepository.findById(subjectId)
                .map(u -> {
                    ObjectNode n = mapper.createObjectNode();
                    n.put("email", u.getEmail());
                    n.put("telephone", u.getPhoneNumber());
                    n.put("prenom", u.getFirstName());
                    n.put("nom", u.getLastName());
                    n.put("indicatifPays", u.getCountryCode());
                    n.put("role", u.getRole() == null ? null : u.getRole().name());
                    n.put("emailVerifie", u.getIsEmailVerified());
                    n.put("telephoneVerifie", u.getIsPhoneVerified());
                    return (JsonNode) n;
                })
                .defaultIfEmpty(mapper.nullNode());
    }

    private Mono<Void> enregistrerParties(String requestId, List<Fragment> fragments) {
        return Flux.fromIterable(fragments)
                .flatMap(f -> {
                    ExportPart p = new ExportPart();
                    p.setRequestId(requestId);
                    p.setServiceName(f.service());
                    p.setStatut(f.statut());
                    p.setOctets(f.octets());
                    p.setDetails(f.detail());
                    p.setCollectedAt(LocalDateTime.now());
                    return parties.save(p);
                })
                .then();
    }

    /**
     * L'archive JSON. Assemblée dans un {@code fromCallable} car la
     * sérialisation est un calcul (et {@code writeValueAsBytes} est déclarée
     * {@code throws}).
     */
    private byte[] serialiser(String subjectId, List<Fragment> fragments) throws Exception {
        ObjectNode racine = mapper.createObjectNode();
        racine.put("format", "SanKadi-RGPD-export-v1");
        racine.put("genereLe", Instant.now().toString());
        racine.put("sujet", subjectId);

        ObjectNode donnees = racine.putObject("donnees");
        ObjectNode indisponibles = mapper.createObjectNode();
        for (Fragment f : fragments) {
            if (f.statut() == StatutPartExport.ECHEC) {
                indisponibles.put(f.service(), f.detail());
            } else if (f.donnees() != null && !f.donnees().isNull()) {
                donnees.set(f.service(), f.donnees());
            }
        }
        if (!indisponibles.isEmpty()) {
            racine.set("servicesIndisponibles", indisponibles);
        }
        return mapper.writeValueAsBytes(racine);
    }

    private Mono<Void> marquerPret(String requestId, String chemin) {
        return requetes.findById(requestId)
                .flatMap(r -> {
                    r.setStatut(StatutExport.PRET);
                    r.setArchivePath(chemin);
                    r.setCompletedAt(LocalDateTime.now());
                    return requetes.save(r)
                            // (b) Prévenir que l'archive est PRÊTE (best-effort).
                            .then(userRepository.findById(r.getSubjectId())
                                    .flatMap(alertes::exportPret)
                                    .onErrorResume(e -> Mono.empty()));
                })
                .doOnSuccess(v -> log.info("Export {} prêt", requestId))
                .then();
    }

    private Mono<Void> marquerEchec(String requestId, Throwable cause) {
        log.error("Export {} en échec : {}", requestId, cause.toString());
        return requetes.findById(requestId)
                .flatMap(r -> {
                    r.setStatut(StatutExport.ECHEC);
                    r.setCompletedAt(LocalDateTime.now());
                    return requetes.save(r);
                })
                .then();
    }

    private int tailleDe(JsonNode json) {
        if (json == null || json.isNull()) {
            return 0;
        }
        return json.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    @Override
    public Mono<EtatExportResponse> etat(String requestId, String appelant) {
        return requetes.findById(requestId)
                // Appartenance : la demande d'un autre est invisible, comme si
                // elle n'existait pas. Ne pas distinguer « pas à vous » de « pas
                // trouvé » évite d'apprendre à un tiers quels identifiants
                // existent.
                .filter(r -> appelant.equals(r.getSubjectId()))
                .flatMap(r -> parties.findByRequestId(requestId)
                        .collectList()
                        .map(ps -> EtatExportResponse.de(r, ps)));
    }

    @Override
    public Mono<String> lienDeTelechargement(String requestId, String appelant) {
        return requetes.findById(requestId)
                .filter(r -> appelant.equals(r.getSubjectId()))
                .filter(r -> r.getStatut() == StatutExport.PRET && r.getArchivePath() != null)
                .flatMap(r -> clientArchive.signer(r.getArchivePath()));
    }

    /**
     * Fragment collecté auprès d'un service, le temps de l'assemblage.
     *
     * @param donnees le contenu JSON, ou nul si VIDE/ECHEC
     */
    private record Fragment(String service, JsonNode donnees, StatutPartExport statut,
                            int octets, String detail) {

        static Fragment collecte(String service, JsonNode json, int octets) {
            boolean vide = json == null || json.isNull()
                    || (json.isObject() && json.isEmpty());
            return new Fragment(service, vide ? null : json,
                    vide ? StatutPartExport.VIDE : StatutPartExport.OK,
                    vide ? 0 : octets, null);
        }

        static Fragment echec(String service, Throwable cause) {
            return new Fragment(service, null, StatutPartExport.ECHEC, 0,
                    cause.getClass().getSimpleName());
        }
    }
}
