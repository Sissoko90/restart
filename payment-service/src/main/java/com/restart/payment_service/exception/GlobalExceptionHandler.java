package com.restart.payment_service.exception;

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
