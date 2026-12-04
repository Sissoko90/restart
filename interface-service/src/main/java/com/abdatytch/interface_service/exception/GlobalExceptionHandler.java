package com.abdatytch.interface_service.exception;

import com.abdatytch.commons.erreur.ReponseErreur;
import com.abdatytch.interface_service.constants.CodeErreurInterface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * Gestionnaire global des exceptions d'interface-service.
 *
 * <p>Émet l'enveloppe UNIQUE {@link ReponseErreur} (champ {@code errorCode},
 * plus de {@code Map} maison ni de {@code {"error":"…"}} brut). Le statut HTTP
 * vient du {@code CodeErreur} du catalogue quand il est présent ; pour les
 * quelques sites encore en code legacy (chaîne), il est déduit du suffixe.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SERVICE = "interface-service";

    private Mono<ResponseEntity<ReponseErreur>> reponse(String errorCode, String message,
                                                        HttpStatus statut, Map<String, String> details) {
        ReponseErreur corps = ReponseErreur.builder()
                .timestamp(LocalDateTime.now())
                .errorCode(errorCode)
                .message(message)
                .service(SERVICE)
                .status(statut.value())
                .details(details)
                .build();
        return Mono.just(ResponseEntity.status(statut).body(corps));
    }

    /** Statut d'un code LEGACY (chaîne) non encore basculé vers le catalogue. */
    private HttpStatus statutLegacy(String code) {
        if (code == null) {
            return HttpStatus.BAD_REQUEST;
        }
        if (code.contains("NOT_FOUND")) {
            return HttpStatus.NOT_FOUND;
        } else if (code.contains("EXISTS") || code.contains("ALREADY")) {
            return HttpStatus.CONFLICT;
        } else if (code.contains("UNAVAILABLE")) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        } else if (code.contains("LOCKED")) {
            return HttpStatus.FORBIDDEN;
        } else if (code.contains("CREDENTIALS") || code.contains("REFRESH_TOKEN")) {
            return HttpStatus.UNAUTHORIZED;
        } else {
            return HttpStatus.BAD_REQUEST;
        }
    }

    @ExceptionHandler(BusinessException.class)
    public Mono<ResponseEntity<ReponseErreur>> handleBusinessException(BusinessException ex) {
        log.warn("Exception métier : {} - {}", ex.getErrorCode(), ex.getMessage());
        HttpStatus statut = ex.getCodeErreur() != null
                ? ex.getCodeErreur().statut()
                : statutLegacy(ex.getErrorCode());
        return reponse(ex.getErrorCode(), ex.getMessage(), statut, null);
    }

    @ExceptionHandler(ProjectLimitExceededException.class)
    public Mono<ResponseEntity<ReponseErreur>> handleProjectLimitExceeded(ProjectLimitExceededException ex) {
        log.warn("Limite de projets atteinte : {}", ex.getMessage());
        return reponse(ex.getErrorCode(), ex.getMessage(), ex.getCodeErreur().statut(), null);
    }

    /**
     * Ressource désignée par un identifiant non devinable : 404.
     * Spring choisit ce gestionnaire (type le plus spécifique) ; le statut vient
     * du code {@code RESSOURCE_INTROUVABLE} porté par l'exception.
     */
    @ExceptionHandler(RessourceIntrouvableException.class)
    public Mono<ResponseEntity<ReponseErreur>> handleRessourceIntrouvable(RessourceIntrouvableException ex) {
        // DEBUG, pas WARN : demander une ressource absente est du trafic normal.
        log.debug("Ressource introuvable : {}", ex.getMessage());
        return reponse(ex.getErrorCode(), ex.getMessage(), ex.getCodeErreur().statut(), null);
    }

    /**
     * Un refus qui porte déjà son statut HTTP : on le respecte. Le corps porte le
     * libellé du statut (pas {@code ex.getReason()}) pour que deux causes de refus
     * d'authentification donnent la même réponse (pas d'oracle) ; le motif réel
     * est journalisé.
     */
    @ExceptionHandler(ResponseStatusException.class)
    public Mono<ResponseEntity<ReponseErreur>> handleResponseStatus(ResponseStatusException ex) {
        HttpStatus statut = HttpStatus.resolve(ex.getStatusCode().value());
        if (statut == null) {
            statut = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        log.warn("Refus {} : {}", statut.value(), ex.getReason());
        return reponse(statut.name(), statut.getReasonPhrase(), statut, null);
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<ReponseErreur>> handleValidationException(WebExchangeBindException ex) {
        log.warn("Erreur de validation : {}", ex.getMessage());
        Map<String, String> details = new HashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(error ->
                details.put(error.getField(), error.getDefaultMessage()));
        return reponse(CodeErreurInterface.VALIDATION.code(),
                CodeErreurInterface.VALIDATION.messageParDefaut(),
                CodeErreurInterface.VALIDATION.statut(), details);
    }

    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<ReponseErreur>> handleGenericException(Exception ex) {
        log.error("Erreur inattendue : {}", ex.getMessage(), ex);
        return reponse(CodeErreurInterface.ERREUR_INTERNE.code(),
                CodeErreurInterface.ERREUR_INTERNE.messageParDefaut(),
                CodeErreurInterface.ERREUR_INTERNE.statut(), null);
    }
}
