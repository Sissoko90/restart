package com.restart.delivery_service.exception;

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
 * Les erreurs rendues par delivery-service, dans l'enveloppe UNIQUE de la
 * plateforme ({@code timestamp/status/error/errorCode/message/service}).
 *
 * <p>{@link RefusExplique} rend son motif (rédigé pour l'appelant). Tout autre
 * {@code ResponseStatusException} (dont {@link DeliveryException}) ne rend que le
 * libellé du statut : un motif interne nomme des classes, des tables, un id.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final String SERVICE = "delivery-service";

    @ExceptionHandler(RefusExplique.class)
    public Mono<ResponseEntity<Map<String, Object>>> refusExplique(RefusExplique ex) {
        HttpStatus statut = resoudre(ex.getStatusCode().value(), HttpStatus.BAD_REQUEST);
        log.warn("Refus {} : {}", statut.value(), ex.getReason());
        return Mono.just(ResponseEntity.status(statut)
                .body(corps(statut.name(), ex.getReason(), statut)));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public Mono<ResponseEntity<Map<String, Object>>> refusAvecStatut(ResponseStatusException ex) {
        HttpStatus statut = resoudre(ex.getStatusCode().value(), HttpStatus.INTERNAL_SERVER_ERROR);
        log.warn("Refus {} : {}", statut.value(), ex.getReason());
        return Mono.just(ResponseEntity.status(statut)
                .body(corps(statut.name(), statut.getReasonPhrase(), statut)));
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public Mono<ResponseEntity<Map<String, Object>>> validation(WebExchangeBindException ex) {
        Map<String, Object> champs = new HashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(erreur -> champs.put(erreur.getField(), erreur.getDefaultMessage()));
        log.warn("Requête invalide : {}", champs.keySet());

        Map<String, Object> reponse = corps("VALIDATION_ERROR", "Requête invalide",
                HttpStatus.BAD_REQUEST);
        reponse.put("champs", champs);
        return Mono.just(ResponseEntity.badRequest().body(reponse));
    }

    @ExceptionHandler(Exception.class)
    public Mono<ResponseEntity<Map<String, Object>>> inattendue(Exception ex) {
        log.error("Erreur inattendue : {}", ex.getMessage(), ex);
        return Mono.just(ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(corps("INTERNAL_ERROR", "Une erreur interne s'est produite",
                        HttpStatus.INTERNAL_SERVER_ERROR)));
    }

    private static HttpStatus resoudre(int code, HttpStatus defaut) {
        HttpStatus statut = HttpStatus.resolve(code);
        return statut == null ? defaut : statut;
    }

    private Map<String, Object> corps(String code, String message, HttpStatus statut) {
        Map<String, Object> reponse = new HashMap<>();
        reponse.put("timestamp", LocalDateTime.now());
        reponse.put("status", statut.value());
        reponse.put("error", statut.getReasonPhrase());
        reponse.put("errorCode", code);
        reponse.put("message", message);
        reponse.put("service", SERVICE);
        return reponse;
    }
}
