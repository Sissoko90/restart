package com.restart.auth_service.repository;

import com.restart.auth_service.entities.ExportRequest;
import com.restart.auth_service.export.StatutExport;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface ExportRequestRepository
        extends ReactiveCrudRepository<ExportRequest, String> {

    Flux<ExportRequest> findBySubjectIdOrderByRequestedAtDesc(String subjectId);

    /** Demandes dans un état donné — sert à refuser un doublon tant qu'une est EN_COURS. */
    Flux<ExportRequest> findBySubjectIdAndStatut(String subjectId, StatutExport statut);
}
