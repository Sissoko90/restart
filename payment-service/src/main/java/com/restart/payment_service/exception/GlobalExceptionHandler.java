package com.restart.payment_service.exception;

import com.restart.payment_service.enums.CodeErreurPaiement;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Traduction des exceptions métier en réponses HTTP (format {code,message,...}). */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /**
     * Erreur métier du paiement. Le statut HTTP découle du {@link CodeErreurPaiement} :
     * seule une INDISPONIBILITÉ est un 503 (dépendance muette) ; un refus métier
     * (inactif, hors bornes, refus du fournisseur) a répondu, donc 4xx.
     */
    @ExceptionHandler(com.restart.payment_service.exception.PaiementException.class)
    public Mono<ResponseEntity<Map<String, Object>>> handlePaiement(
            com.restart.payment_service.exception.PaiementException ex) {
        HttpStatus status = statutPour(ex.getCode());
        if (status.is5xxServerError()) {
            log.error("Paiement indisponible : {}", ex.getMessage());
        } else {
            log.warn("Paiement refusé ({}) : {}", ex.getCode(), ex.getMessage());
        }
        return Mono.just(ResponseEntity.status(status)
                .body(body(status, ex.getCode().name(), ex.getMessage())));
    }

    /**
     * La régénération de référence a échoué de façon répétée : ne doit pas remonter
     * au client (le service réessaie), mais si elle s'échappe, c'est un refus
     * d'initiation (422), pas une panne.
     */
    @ExceptionHandler(ReferenceUniqueDejaVueException.class)
    public Mono<ResponseEntity<Map<String, Object>>> handleReference(ReferenceUniqueDejaVueException ex) {
        log.warn("Référence de paiement en conflit persistant : {}", ex.getMessage());
        return Mono.just(ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(body(HttpStatus.UNPROCESSABLE_ENTITY, "INITIATION_REFUSEE", ex.getMessage())));
    }

    private HttpStatus statutPour(CodeErreurPaiement code) {
        return switch (code) {
            case FOURNISSEUR_INDISPONIBLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case FOURNISSEUR_INACTIF -> HttpStatus.CONFLICT;
            case MONTANT_HORS_BORNES -> HttpStatus.BAD_REQUEST;
            case INITIATION_REFUSEE -> HttpStatus.UNPROCESSABLE_ENTITY;
            case PAIEMENT_INTROUVABLE -> HttpStatus.NOT_FOUND;
        };
    }

    @ExceptionHandler(FournisseurIntrouvableException.class)
    public Mono<ResponseEntity<Map<String, Object>>> handleIntrouvable(FournisseurIntrouvableException ex) {
        log.warn("{}", ex.getMessage());
        return Mono.just(ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(body(HttpStatus.NOT_FOUND, "PAYMENT_PROVIDER_NOT_FOUND", ex.getMessage())));
    }

    @ExceptionHandler(ActivationRefuseeException.class)
    public Mono<ResponseEntity<Map<String, Object>>> handleActivation(ActivationRefuseeException ex) {
        log.warn("{}", ex.getMessage());
        return Mono.just(ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, "PAYMENT_PROVIDER_NOT_CONFIGURED", ex.getMessage())));
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<Map<String, Object>>> handleValidation(WebExchangeBindException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + " : " + error.getDefaultMessage())
                .reduce((a, b) -> a + " ; " + b)
                .orElse("Requête invalide");
        return Mono.just(ResponseEntity.badRequest()
                .body(body(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message)));
    }

    private Map<String, Object> body(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("code", code);
        body.put("message", message);
        return body;
    }
}
