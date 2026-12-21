package com.restart.auth_service.entities;

import com.restart.auth_service.export.StatutExport;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Trace d'une demande d'export (droit d'accès, RGPD art. 15).
 *
 * <p>Ne contient <b>aucune donnée personnelle</b> : seulement l'identifiant
 * technique du porteur et le chemin de l'archive assemblée, qui vit hors base
 * (media-service) derrière une URL signée à durée courte. Y conserver la charge
 * utile ferait de ce registre la copie permanente qu'il sert justement à
 * éviter.
 */
@Getter
@Setter
@Table("export_requests")
public class ExportRequest extends BaseEntity {

    @Column("subject_id")
    private String subjectId;

    @Column("requested_at")
    private LocalDateTime requestedAt;

    /** Qui a déclenché : la personne elle-même, ou un administrateur. */
    @Column("requested_by")
    private String requestedBy;

    @Column("statut")
    private StatutExport statut;

    /**
     * Chemin de l'objet dans media-service. Jamais une URL : celle-ci est
     * regénérée, signée et à échéance courte, à chaque téléchargement.
     */
    @Column("archive_path")
    private String archivePath;

    /** Renseigné quand l'assemblage aboutit (PRET) ou échoue (ECHEC). */
    @Column("completed_at")
    private LocalDateTime completedAt;
}
