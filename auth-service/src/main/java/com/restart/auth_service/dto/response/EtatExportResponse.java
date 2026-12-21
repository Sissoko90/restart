package com.restart.auth_service.dto.response;

import com.restart.auth_service.entities.ExportPart;
import com.restart.auth_service.entities.ExportRequest;
import com.restart.auth_service.export.StatutExport;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * État d'avancement d'un export, service par service.
 *
 * <p>C'est la réponse qui démontre la conformité à l'article 15 : sa forme est
 * un type, pas une {@code Map} assemblée à la main, pour qu'elle apparaisse dans
 * OpenAPI et que l'appelant sache quoi lire.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "État d'avancement d'un export")
public class EtatExportResponse {

    @Schema(description = "Identifiant de la demande au registre")
    private String requestId;

    @Schema(description = "Horodatage de la demande")
    private LocalDateTime demandeLe;

    @Schema(description = "EN_COURS, PRET ou ECHEC")
    private String statut;

    @Schema(description = "Nul tant que l'assemblage n'est pas achevé")
    private LocalDateTime termineLe;

    @Schema(description = "Vrai lorsque l'archive peut être téléchargée")
    private boolean telechargeable;

    @Schema(description = "Ce qui a été collecté, service par service")
    private List<PartieExport> parties;

    /** Collecte auprès d'un service. */
    @Schema(description = "Collecte auprès d'un service")
    public record PartieExport(
            String service,
            String statut,
            Integer octets,
            String detail,
            LocalDateTime collecteLe) {

        public static PartieExport de(ExportPart p) {
            return new PartieExport(
                    p.getServiceName(),
                    p.getStatut() == null ? null : p.getStatut().name(),
                    p.getOctets(),
                    p.getDetails() == null ? "" : p.getDetails(),
                    p.getCollectedAt());
        }
    }

    public static EtatExportResponse de(ExportRequest r, List<ExportPart> parts) {
        boolean pret = r.getStatut() == StatutExport.PRET && r.getArchivePath() != null;
        return EtatExportResponse.builder()
                .requestId(r.getId())
                .demandeLe(r.getRequestedAt())
                .statut(r.getStatut() == null ? null : r.getStatut().name())
                .termineLe(r.getCompletedAt())
                .telechargeable(pret)
                .parties(parts.stream().map(PartieExport::de).toList())
                .build();
    }
}
