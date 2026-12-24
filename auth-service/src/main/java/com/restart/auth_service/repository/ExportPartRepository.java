package com.restart.auth_service.repository;

import com.restart.auth_service.entities.ExportPart;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface ExportPartRepository
        extends ReactiveCrudRepository<ExportPart, String> {

    Flux<ExportPart> findByRequestId(String requestId);
}
