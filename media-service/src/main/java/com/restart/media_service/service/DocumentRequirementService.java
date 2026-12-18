package com.restart.media_service.service;

import com.restart.media_service.dto.response.StatutVendeurResponse;
import com.restart.media_service.dto.response.UserDocumentStatusResponse;
import com.restart.media_service.enums.UserRole;
import reactor.core.publisher.Mono;

/**
 * Service pour gérer les exigences de documents basées sur le système dynamique
 */
public interface DocumentRequirementService {
    
    /**
     * Récupérer le statut de complétion des documents pour un utilisateur
     * Utilise le système dynamique DocumentTypeConfig et DocumentRoleRequirement
     */
    Mono<UserDocumentStatusResponse> getUserDocumentStatus(String userId, UserRole userRole);
    
    /**
     * Récupérer uniquement les documents manquants pour un utilisateur
     */
    Mono<UserDocumentStatusResponse> getMissingDocuments(String userId, UserRole userRole);
    
    /**
     * Initialiser les exigences de documents pour un utilisateur
     */
    Mono<Void> initializeUserDocumentRequirements(String userId, UserRole userRole);

    /**
     * L'état des pièces exigées pour DEVENIR VENDEUR (ouvrir une boutique) :
     * les affectations obligatoires du rôle MERCHANT, avec pour chacune si elle
     * est déjà soumise par cet utilisateur. {@code pret} = toutes soumises.
     */
    Mono<StatutVendeurResponse> statutVendeur(String userId);
}
