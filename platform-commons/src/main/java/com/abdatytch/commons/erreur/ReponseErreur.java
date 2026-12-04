package com.abdatytch.commons.erreur;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * L'enveloppe JSON UNIQUE des erreurs de la plateforme.
 *
 * <p>Avant, chaque service rendait sa propre forme : auth-service portait le
 * code sous {@code code}, les autres sous {@code errorCode}, interface-service
 * rendait du {@code {"error":"…"}} brut. Le frontend lisait les trois. Cette
 * classe met fin à la divergence : le code est TOUJOURS sous {@code errorCode}.
 *
 * <p>Écrite en Java pur (platform-commons n'a pas Lombok) avec un petit
 * builder maison. {@code @JsonInclude(NON_NULL)} : un champ absent ne pollue
 * pas le corps (pas de {@code details} vide, pas de {@code service} nul).
 *
 * <p>Champs :
 * <ul>
 *   <li>{@code timestamp} — l'instant du refus ;</li>
 *   <li>{@code errorCode} — la chaîne stable (le contrat) ;</li>
 *   <li>{@code message} — le libellé français, déjà interpolé ;</li>
 *   <li>{@code service} — quel service a refusé (diagnostic) ;</li>
 *   <li>{@code status} — le statut HTTP, en clair dans le corps ;</li>
 *   <li>{@code details} — les erreurs de saisie, champ → message.</li>
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ReponseErreur {

    private final LocalDateTime timestamp;
    private final String errorCode;
    private final String message;
    private final String service;
    private final Integer status;
    private final Map<String, String> details;

    private ReponseErreur(Builder b) {
        this.timestamp = b.timestamp != null ? b.timestamp : LocalDateTime.now();
        this.errorCode = b.errorCode;
        this.message = b.message;
        this.service = b.service;
        this.status = b.status;
        this.details = b.details;
    }

    public static Builder builder() {
        return new Builder();
    }

    public LocalDateTime getTimestamp() {
        return timestamp;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getMessage() {
        return message;
    }

    public String getService() {
        return service;
    }

    public Integer getStatus() {
        return status;
    }

    public Map<String, String> getDetails() {
        return details;
    }

    /** Petit builder maison (pas de Lombok dans platform-commons). */
    public static final class Builder {
        private LocalDateTime timestamp;
        private String errorCode;
        private String message;
        private String service;
        private Integer status;
        private Map<String, String> details;

        public Builder timestamp(LocalDateTime timestamp) {
            this.timestamp = timestamp;
            return this;
        }

        public Builder errorCode(String errorCode) {
            this.errorCode = errorCode;
            return this;
        }

        public Builder message(String message) {
            this.message = message;
            return this;
        }

        public Builder service(String service) {
            this.service = service;
            return this;
        }

        public Builder status(Integer status) {
            this.status = status;
            return this;
        }

        public Builder details(Map<String, String> details) {
            this.details = details;
            return this;
        }

        public ReponseErreur build() {
            return new ReponseErreur(this);
        }
    }
}
