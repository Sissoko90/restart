package com.restart.auth_service.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Accusé d'une demande d'export.
 *
 * <p>L'identifiant retourné est à conserver : il permet d'interroger l'état de
 * l'export et d'en obtenir le téléchargement une fois l'archive prête.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Demande d'export enregistrée")
public class DemandeExportResponse {

    @Schema(description = "Identifiant de la demande au registre")
    private String requestId;

    @Schema(description = "Consigne destinée à la personne")
    private String message;

    public static DemandeExportResponse de(String requestId, String message) {
        return DemandeExportResponse.builder()
                .requestId(requestId)
                .message(message)
                .build();
    }
}
