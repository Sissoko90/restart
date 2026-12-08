package com.restart.security_service.dto.response;

import com.restart.security_service.entities.PaysBloque;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Un pays refuse, avec le motif et l'auteur de la decision. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Pays refuse, et la trace de la decision")
public class PaysBloqueResponse {

    @Schema(description = "Code ISO 3166-1 alpha-2, en majuscules", example = "KP")
    private String codeIso;

    @Schema(description = "Pourquoi ce pays est refuse")
    private String motif;

    @Schema(description = "Qui a decide (UUID stable, fait foi)")
    private String bloquePar;

    @Schema(description = "Nom lisible de l'auteur du blocage (email/nom), pour affichage")
    private String bloqueParLibelle;

    private Instant creeLe;

    @Schema(description = "Vrai si le refus s'applique encore")
    private Boolean actif;

    @Schema(description = "Levee du refus. Absent si le refus court toujours")
    private Instant leveeLe;

    @Schema(description = "Qui a leve le refus (UUID stable, fait foi)")
    private String leveePar;

    @Schema(description = "Nom lisible de l'auteur de la levee (email/nom), pour affichage")
    private String leveeParLibelle;

    public static PaysBloqueResponse de(PaysBloque pays) {
        return PaysBloqueResponse.builder()
                .codeIso(pays.getCodeIso())
                .motif(pays.getMotif())
                .bloquePar(pays.getBloquePar())
                .bloqueParLibelle(pays.getBloqueParLibelle())
                .creeLe(pays.getCreeLe())
                .actif(pays.estActif())
                .leveeLe(pays.getLeveeLe())
                .leveePar(pays.getLeveePar())
                .leveeParLibelle(pays.getLeveeParLibelle())
                .build();
    }
}
