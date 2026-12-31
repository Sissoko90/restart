package com.restart.media_service.repository;

import com.restart.media_service.entity.DocumentTypeConfig;
import com.restart.media_service.enums.DocumentCategory;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface DocumentTypeConfigRepository extends ReactiveMongoRepository<DocumentTypeConfig, String> {
    
    Mono<DocumentTypeConfig> findByCode(String code);
    
    Flux<DocumentTypeConfig> findByIsActiveTrue();
    
    Flux<DocumentTypeConfig> findByCategory(DocumentCategory category);
    
    Flux<DocumentTypeConfig> findByCategoryAndIsActiveTrue(DocumentCategory category, Boolean isActive);
    
    Mono<Boolean> existsByCode(String code);

    /**
     * Les types d'images PUBLIQUES (signables sans proprietaire : photo de
     * produit, logo et couverture de boutique). Ils ne sont PAS des pieces de
     * dossier : ils ne passent pas par la validation humaine de l'administration
     * et n'apparaissent pas dans le dossier d'une personne.
     */
    Flux<DocumentTypeConfig> findBySignableSansProprietaireTrue();
}
