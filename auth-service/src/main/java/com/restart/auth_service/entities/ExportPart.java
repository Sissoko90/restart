package com.restart.auth_service.entities;

import com.restart.auth_service.export.StatutPartExport;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Preuve de collecte auprès d'un service, pour une demande d'export.
 *
 * <p>Une ligne par service interrogé. La contrainte d'unicité
 * {@code (request_id, service_name)} rend l'enregistrement idempotent : une
 * reprise ne double pas les lignes.
 */
@Getter
@Setter
@Table("export_parts")
public class ExportPart extends BaseEntity {

    @Column("request_id")
    private String requestId;

    @Column("service_name")
    private String serviceName;

    @Column("statut")
    private StatutPartExport statut;

    /** Taille du fragment collecté, pour le registre. Zéro si VIDE ou ECHEC. */
    @Column("octets")
    private Integer octets;

    @Column("details")
    private String details;

    @Column("collected_at")
    private LocalDateTime collectedAt;
}
