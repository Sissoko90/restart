package com.restart.media_service.service.impl;

import com.restart.media_service.dto.response.PiecesCompletesResponse;
import com.restart.media_service.dto.response.StatutVendeurResponse;
import com.restart.media_service.dto.response.UserDocumentStatusResponse;
import com.restart.media_service.entity.DocumentTypeConfig;
import com.restart.media_service.entity.MediaFile;
import com.restart.media_service.entity.UserDocumentRequirement;
import com.restart.media_service.enums.DocumentStatus;
import com.restart.media_service.enums.UserRole;
import com.restart.media_service.repository.DocumentRoleRequirementRepository;
import com.restart.media_service.repository.DocumentTypeConfigRepository;
import com.restart.media_service.repository.MediaFileRepository;
import com.restart.media_service.repository.UserDocumentRequirementRepository;
import com.restart.media_service.service.DocumentRequirementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentRequirementServiceImpl implements DocumentRequirementService {
    
    private final DocumentRoleRequirementRepository roleRequirementRepository;
    private final DocumentTypeConfigRepository documentTypeConfigRepository;
    private final UserDocumentRequirementRepository userDocumentRequirementRepository;
    private final MediaFileRepository mediaFileRepository;
    
    @Override
    public Mono<UserDocumentStatusResponse> getUserDocumentStatus(String userId, UserRole userRole) {
        log.info("Getting document status for user {} with role {}", userId, userRole);
        
        return initializeUserDocumentRequirements(userId, userRole)
            .then(buildDocumentStatusResponse(userId, userRole, false));
    }
    
    @Override
    public Mono<UserDocumentStatusResponse> getMissingDocuments(String userId, UserRole userRole) {
        log.info("Getting missing documents for user {} with role {}", userId, userRole);
        
        return initializeUserDocumentRequirements(userId, userRole)
            .then(buildDocumentStatusResponse(userId, userRole, true));
    }
    
    /** Une pièce est « soumise » dès qu'un fichier existe et n'a pas été rejeté. */
    private static final Set<DocumentStatus> SOUMISE =
        EnumSet.of(DocumentStatus.UPLOADED, DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED);

    @Override
    public Mono<StatutVendeurResponse> statutVendeur(String userId) {
        log.info("Statut vendeur (pièces exigées MERCHANT) pour {}", userId);
        // Les pièces exigées pour ouvrir une boutique = affectations obligatoires
        // du rôle MERCHANT. Ajouter une pièce obligatoire à MERCHANT l'ajoute ici.
        return roleRequirementRepository
            .findByUserRoleAndMandatoryAndIsActiveTrue(UserRole.MERCHANT, true, true)
            .collectList()
            .flatMap(exigences -> mediaFileRepository.findByUserId(userId).collectList()
                .flatMap(fichiers -> {
                    Set<String> codesSoumis = fichiers.stream()
                        .filter(f -> f.getStatus() != null && SOUMISE.contains(f.getStatus()))
                        .map(MediaFile::getDocumentTypeCode)
                        .collect(Collectors.toSet());
                    return Flux.fromIterable(exigences)
                        .concatMap(req -> documentTypeConfigRepository.findByCode(req.getDocumentTypeCode())
                            .map(cfg -> new StatutVendeurResponse.PieceVendeur(
                                req.getDocumentTypeCode(),
                                cfg.getDisplayName(),
                                Boolean.TRUE.equals(cfg.getRequiresNumber()),
                                codesSoumis.contains(req.getDocumentTypeCode())))
                            .defaultIfEmpty(new StatutVendeurResponse.PieceVendeur(
                                req.getDocumentTypeCode(), req.getDocumentTypeCode(), false,
                                codesSoumis.contains(req.getDocumentTypeCode()))))
                        .collectList()
                        .map(pieces -> new StatutVendeurResponse(
                            pieces.stream().allMatch(StatutVendeurResponse.PieceVendeur::soumise), pieces));
                }));
    }

    @Override
    public Mono<PiecesCompletesResponse> piecesCompletes(String userId, List<String> typesCodes) {
        if (typesCodes == null || typesCodes.isEmpty()) {
            // Aucune pièce exigée = rien ne manque. L'appelant porte la liste ;
            // une liste vide est une politique valide (pas une erreur).
            return Mono.just(new PiecesCompletesResponse(true, List.of()));
        }
        List<String> demandes = typesCodes.stream().distinct().toList();
        return mediaFileRepository.findByUserId(userId).collectList()
            .map(fichiers -> {
                Set<String> codesSoumis = fichiers.stream()
                    .filter(f -> f.getStatus() != null && SOUMISE.contains(f.getStatus()))
                    .map(MediaFile::getDocumentTypeCode)
                    .collect(Collectors.toSet());
                List<String> manquantes = demandes.stream()
                    .filter(code -> !codesSoumis.contains(code))
                    .toList();
                return new PiecesCompletesResponse(manquantes.isEmpty(), manquantes);
            });
    }

    @Override
    public Mono<List<String>> referencesValides(String proprietaire, Map<String, String> references) {
        if (proprietaire == null || proprietaire.isBlank() || references == null || references.isEmpty()) {
            return Mono.just(List.of());
        }
        // On ne charge QUE les fichiers du propriétaire : une référence vers la
        // pièce d'un tiers ne trouvera jamais de correspondance, sans qu'on ait à
        // révéler qu'elle existe. On indexe documentId → type, en écartant les
        // fichiers rejetés ou supprimés (mêmes règles que les autres lectures).
        return mediaFileRepository.findByUserId(proprietaire).collectList()
            .map(fichiers -> {
                Map<String, String> typeParId = new HashMap<>();
                for (MediaFile f : fichiers) {
                    if (f.getDeletedAt() == null && f.getStatus() != null && SOUMISE.contains(f.getStatus())) {
                        typeParId.put(f.getId(), f.getDocumentTypeCode());
                    }
                }
                List<String> valides = new ArrayList<>();
                references.forEach((documentId, typeAttendu) -> {
                    if (typeAttendu != null && typeAttendu.equals(typeParId.get(documentId))) {
                        valides.add(documentId);
                    }
                });
                return valides;
            });
    }

    @Override
    public Mono<Void> initializeUserDocumentRequirements(String userId, UserRole userRole) {
        return roleRequirementRepository.findByUserRoleAndIsActiveTrue(userRole, true)
            .flatMap(roleReq -> 
                userDocumentRequirementRepository.findByUserIdAndDocumentTypeCode(userId, roleReq.getDocumentTypeCode())
                    .switchIfEmpty(Mono.defer(() -> {
                        UserDocumentRequirement newReq = UserDocumentRequirement.builder()
                            .userId(userId)
                            .userRole(userRole)
                            .documentTypeCode(roleReq.getDocumentTypeCode())
                            .mandatory(roleReq.getMandatory())
                            .completed(false)
                            .uploadAttempts(0)
                            .rejectionCount(0)
                            .build();
                        
                        newReq.setCreatedBy(userId);
                        
                        return userDocumentRequirementRepository.save(newReq)
                            .doOnSuccess(saved -> log.debug("Initialized requirement: {}", saved.getDocumentTypeCode()));
                    }))
            )
            .then();
    }
    
    private Mono<UserDocumentStatusResponse> buildDocumentStatusResponse(String userId, UserRole userRole, boolean onlyMissing) {
        return userDocumentRequirementRepository.findByUserIdAndUserRole(userId, userRole)
            .collectList()
            .flatMap(requirements -> {
                if (requirements.isEmpty()) {
                    return Mono.just(UserDocumentStatusResponse.builder()
                        .userId(userId)
                        .userRole(userRole)
                        .totalRequired(0)
                        .completed(0)
                        .pending(0)
                        .missingMandatory(List.of())
                        .requirements(List.of())
                        .isComplete(true)
                        .completionPercentage(100.0)
                        .build());
                }
                
                List<UserDocumentRequirement> filteredReqs = onlyMissing 
                    ? requirements.stream().filter(r -> !r.getCompleted()).collect(Collectors.toList())
                    : requirements;
                
                return Flux.fromIterable(filteredReqs)
                    .flatMap(req -> 
                        documentTypeConfigRepository.findByCode(req.getDocumentTypeCode())
                            .map(docType -> buildRequirementDetail(req, docType))
                    )
                    .collectList()
                    .map(details -> {
                        long totalRequired = requirements.stream().filter(UserDocumentRequirement::getMandatory).count();
                        long completed = requirements.stream().filter(UserDocumentRequirement::getCompleted).count();
                        long pending = totalRequired - completed;
                        
                        List<String> missingMandatory = requirements.stream()
                            .filter(r -> r.getMandatory() && !r.getCompleted())
                            .map(UserDocumentRequirement::getDocumentTypeCode)
                            .collect(Collectors.toList());
                        
                        double completionPercentage = totalRequired > 0 
                            ? (completed * 100.0) / totalRequired 
                            : 100.0;
                        
                        return UserDocumentStatusResponse.builder()
                            .userId(userId)
                            .userRole(userRole)
                            .totalRequired((int) totalRequired)
                            .completed((int) completed)
                            .pending((int) pending)
                            .missingMandatory(missingMandatory)
                            .requirements(details)
                            .isComplete(missingMandatory.isEmpty())
                            .completionPercentage(completionPercentage)
                            .build();
                    });
            });
    }
    
    private UserDocumentStatusResponse.DocumentRequirementDetail buildRequirementDetail(
            UserDocumentRequirement req, DocumentTypeConfig docType) {
        
        return UserDocumentStatusResponse.DocumentRequirementDetail.builder()
            .documentTypeCode(req.getDocumentTypeCode())
            .documentTypeName(docType.getDisplayName())
            .category(docType.getCategory())
            .mandatory(req.getMandatory())
            .completed(req.getCompleted())
            .requiresNumber(docType.getRequiresNumber())
            .requiresExpirationDate(docType.getRequiresExpirationDate())
            .requiresCategory(docType.getRequiresCategory())
            .availableCategories(docType.getAvailableCategories())
            .currentDocumentId(req.getCurrentDocumentId())
            .documentNumber(req.getDocumentNumber())
            .documentCategory(req.getDocumentCategory())
            .uploadAttempts(req.getUploadAttempts())
            .rejectionCount(req.getRejectionCount())
            .build();
    }
}
