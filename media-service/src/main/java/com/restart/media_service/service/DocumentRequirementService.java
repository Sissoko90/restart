package com.restart.media_service.service;

import com.restart.media_service.dto.response.PiecesCompletesResponse;
import com.restart.media_service.dto.response.StatutVendeurResponse;
import com.restart.media_service.dto.response.UserDocumentStatusResponse;
import com.restart.media_service.enums.UserRole;
import reactor.core.publisher.Mono;

import java.util.List;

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

    /**
     * L'état de dépôt d'une LISTE de types de documents pour un utilisateur, sans
     * référence à un rôle : l'appelant interne porte lui-même la liste des pièces
     * qu'il exige (ex. delivery-service pour l'adhésion d'un partenaire : RCCM,
     * NIF). media reste le coffre — il dit seulement ce qui est déposé.
     *
     * <p>Une pièce est « déposée » selon la même règle que {@link #statutVendeur}
     * (un fichier existe et n'a pas été rejeté). {@code complet = true} si tous les
     * types demandés sont déposés ; {@code manquantes} liste les autres.
     */
    Mono<PiecesCompletesResponse> piecesCompletes(String userId, List<String> typesCodes);
}
