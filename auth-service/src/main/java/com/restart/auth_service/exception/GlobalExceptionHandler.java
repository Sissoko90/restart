package com.abdatytch.auth_service.exception;

import com.abdatytch.auth_service.constants.AppConstants;
import com.abdatytch.auth_service.constants.ErrorCode;
import com.abdatytch.commons.erreur.ReponseErreur;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.support.WebExchangeBindException;
import org.springframework.web.server.ServerWebInputException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Transforme les exceptions en {@link ReponseErreur} — l'enveloppe UNIQUE de la
 * plateforme (champ {@code errorCode}, pas {@code code}).
 *
 * <p>Le statut HTTP n'est plus calculé ici : il est porté par chaque
 * {@link ErrorCode} (méthode {@code statut()}). Le handler choisit le bon code
 * et laisse le code décider de son statut.
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    private static final String SERVICE = "auth-service";

    /** Monte la réponse : errorCode + message + service + status (porté par le code). */
    private ResponseEntity<ReponseErreur> reponse(ErrorCode code, String message,
                                                  Map<String, String> details) {
        ReponseErreur corps = ReponseErreur.builder()
                .timestamp(LocalDateTime.now())
                .errorCode(code.getCode())
                .message(message != null ? message : code.getMessage())
                .service(SERVICE)
                .status(code.statut().value())
                .details(details)
                .build();
        return ResponseEntity.status(code.statut()).body(corps);
    }

    @ExceptionHandler(AuthException.class)
    public ResponseEntity<ReponseErreur> handleAuthException(AuthException ex) {
        // Garde contre le constructeur AuthException(String) qui laisse errorCode
        // null : on retombe proprement sur une erreur interne au lieu d'un NPE
        // (ex.getErrorCode().getCode()) qui aurait fini en 500 opaque.
        ErrorCode code = ex.getErrorCode() != null ? ex.getErrorCode() : ErrorCode.INTERNAL_SERVER_ERROR;

        if (isBusinessLogicError(code)) {
            log.warn("Erreur métier : {} - {}", code.getCode(), ex.getMessage());
        } else {
            log.error("Exception d'authentification : {} - {}", code.getCode(), ex.getMessage());
        }

        return reponse(code, ex.getMessage(), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ReponseErreur> handleValidationException(MethodArgumentNotValidException ex) {
        log.error(AppConstants.LOG_VALIDATION_ERROR, ex.getMessage());
        return reponse(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.getMessage(),
                erreursDeSaisie(ex.getBindingResult().getAllErrors()));
    }

    @ExceptionHandler(WebExchangeBindException.class)
    public ResponseEntity<ReponseErreur> handleWebExchangeBindException(WebExchangeBindException ex) {
        log.error(AppConstants.LOG_VALIDATION_ERROR, ex.getMessage());
        return reponse(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.getMessage(),
                erreursDeSaisie(ex.getBindingResult().getAllErrors()));
    }

    /**
     * Ressource absente : 404, et non 500 (un identifiant inexistant est un cas
     * normal, pas une panne — la supervision ne doit pas compter un 5xx).
     */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ReponseErreur> handleResourceNotFound(ResourceNotFoundException ex) {
        log.warn("Ressource absente : {}", ex.getMessage());
        return reponse(ErrorCode.USER_NOT_FOUND, ex.getMessage(), null);
    }

    /**
     * Ressource déjà existante : 409, et non 500.
     *
     * <p>Sans ce handler, {@code ResourceAlreadyExistsException} tombait dans le
     * fourre-tout et rendait « Erreur interne du serveur » — un conflit d'état
     * annoncé comme une défaillance. {@code USER_ALREADY_EXISTS} (nom contenant
     * ALREADY) porte un statut 409.
     */
    @ExceptionHandler(ResourceAlreadyExistsException.class)
    public ResponseEntity<ReponseErreur> handleResourceAlreadyExists(ResourceAlreadyExistsException ex) {
        log.warn("Ressource déjà existante : {}", ex.getMessage());
        return reponse(ErrorCode.USER_ALREADY_EXISTS, ex.getMessage(), null);
    }

    /**
     * Argument invalide fourni par l'appelant : 400, message conservé.
     * {@code IllegalArgumentException} dit par contrat que l'appelant a fourni
     * une valeur invalide. Un état interne incohérent reste en 500 ({@code
     * IllegalStateException}/{@code NullPointerException} ne passent pas ici).
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ReponseErreur> handleIllegalArgument(IllegalArgumentException ex) {
        log.warn("Requête invalide : {}", ex.getMessage());
        return reponse(ErrorCode.VALIDATION_ERROR, ex.getMessage(), null);
    }

    /**
     * Entrée de requête mal formée (paramètre obligatoire absent, valeur
     * inconvertible, corps illisible) : 400, et non 500. La raison de Spring est
     * conservée car elle décrit ce que l'appelant doit corriger.
     */
    @ExceptionHandler(ServerWebInputException.class)
    public ResponseEntity<ReponseErreur> handleServerWebInput(ServerWebInputException ex) {
        log.warn("Entrée de requête invalide : {}", ex.getReason());
        return reponse(ErrorCode.VALIDATION_ERROR,
                ex.getReason() == null ? ErrorCode.VALIDATION_ERROR.getMessage() : ex.getReason(),
                null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ReponseErreur> handleGenericException(Exception ex) {
        log.error(AppConstants.AUTH_UNEXPECTED_EXCEPTION, ex);
        return reponse(ErrorCode.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_SERVER_ERROR.getMessage(), null);
    }

    private Map<String, String> erreursDeSaisie(List<ObjectError> erreurs) {
        Map<String, String> details = new HashMap<>();
        erreurs.forEach(error -> {
            String champ = ((FieldError) error).getField();
            details.put(champ, error.getDefaultMessage());
        });
        return details;
    }

    /**
     * Distingue une erreur attendue (log WARN) d'une défaillance (log ERROR).
     * Le test porte sur le NOM de la constante, pas sur la chaîne de code.
     */
    private boolean isBusinessLogicError(ErrorCode errorCode) {
        String code = errorCode.getCode();
        String nom = errorCode.name();

        return code.startsWith("VER_")
                || code.startsWith("VAL_")
                || (code.startsWith("AUTH_") && (nom.contains("INVALID_CREDENTIALS")
                        || nom.contains("ACCOUNT_LOCKED")
                        || nom.contains("NOT_VERIFIED")))
                || (code.startsWith("REG_") && (nom.contains("ALREADY_EXISTS")
                        || nom.contains("INVALID_FORMAT")))
                || (code.startsWith("2FA_") && nom.contains("INVALID"));
    }
}
