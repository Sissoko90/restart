package com.restart.media_service.web;

import com.restart.media_service.dto.request.DocumentUploadRequest;
import com.restart.media_service.dto.response.DocumentDetailResponse;
import com.restart.media_service.dto.response.DocumentListResponse;
import com.restart.media_service.dto.response.DocumentUploadResponse;
import com.restart.media_service.dto.response.UserDocumentStatusResponse;
import com.restart.media_service.enums.UserRole;
import com.restart.media_service.service.DocumentRequirementService;
import com.restart.media_service.service.DocumentService;
import com.restart.media_service.service.StreamingUploadService;
import com.restart.media_service.service.DocumentTypeValidationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RequiredArgsConstructor
@Slf4j
@RestController
@RequestMapping("/media")
public class DocumentController {

    private final DocumentService documentService;
    private final StreamingUploadService streamingUploadService;
    private final DocumentRequirementService documentRequirementService;
    private final DocumentTypeValidationService documentTypeValidationService;

    /**
     * Le rôle porté par le jeton, sans jamais lever.
     *
     * <h3>Le défaut que ce repli ferme</h3>
     *
     * Le code était {@code UserRole.valueOf(roleStr.replace("ROLE_", ""))}, nu.
     * Or la copie de {@code UserRole} de ce module ne connaissait que neuf
     * valeurs sur les douze qu'émet auth-service : un <b>super administrateur
     * qui envoyait un document levait une {@code IllegalArgumentException}</b>,
     * et un locataire ou un développeur tiers de même.
     *
     * <p>La parité est rétablie, donc le cas ne devrait plus se produire. Ce
     * repli reste comme garde-fou : les deux listes sont tenues à la main, et
     * celle d'auth-service peut gagner une valeur avant celle-ci.
     *
     * <p>Le repli va vers {@code USER}, c'est-à-dire vers <b>moins</b> de
     * privilèges. Un rôle non reconnu ne doit jamais ouvrir plus de portes que
     * prévu — au pire il en ferme, ce qui se constate et se corrige.
     */
    private UserRole roleDuJeton(String role) {
        if (role == null || role.isBlank()) {
            return UserRole.USER;
        }
        try {
            return UserRole.valueOf(role.replace("ROLE_", ""));
        } catch (IllegalArgumentException inconnu) {
            log.warn("Role inconnu dans le jeton : {} — traite comme USER", nettoyerPourJournal(role));
            return UserRole.USER;
        }
    }

    /**
     * Seuls un administrateur peut consulter les exigences d'un AUTRE rôle.
     *
     * <h3>Le défaut que ceci ferme</h3>
     *
     * {@code getUserDocumentStatus} et {@code getDocumentRequirements} prenaient
     * un {@code ?userRole=} et s'en servaient tel quel. N'importe qui pouvait
     * donc passer {@code ?userRole=ADMIN} pour lire les exigences d'un rôle qui
     * n'est pas le sien — une fuite de la structure documentaire d'autres rôles.
     *
     * <p>La règle : le rôle effectif est <b>toujours</b> celui du jeton, sauf
     * pour un administrateur, à qui le paramètre sert légitimement à inspecter
     * les exigences d'un rôle donné. Pour un non-admin, le paramètre est
     * <b>ignoré</b>, pas refusé : un faux 403 dérouterait un client qui n'a rien
     * demandé de malveillant (un paramètre collé par mégarde).
     */
    private UserRole roleEffectif(UserRole demande, UserRole roleJeton) {
        boolean estAdmin = roleJeton == UserRole.ADMIN || roleJeton == UserRole.SUPER_ADMIN;
        if (estAdmin && demande != null) {
            return demande;
        }
        if (demande != null && demande != roleJeton) {
            log.warn("Parametre userRole={} ignore pour un non-admin (role du jeton : {})",
                demande, roleJeton);
        }
        return roleJeton;
    }

    /**
     * Retire les retours chariot et sauts de ligne d'une valeur fournie par le
     * client avant de la journaliser.
     *
     * <p>Le défaut que ceci ferme : le nom de fichier d'un envoi est choisi par
     * l'appelant et était journalisé brut. Un nom contenant {@code \r\n} y
     * injecterait de fausses lignes de journal — une entrée forgée, voire un
     * en-tête de log falsifié (CRLF injection). On neutralise aussi les autres
     * caractères de contrôle, et on borne la longueur.
     */
    private static String nettoyerPourJournal(String valeur) {
        if (valeur == null) {
            return null;
        }
        String propre = valeur.replaceAll("[\\r\\n\\t\\p{Cntrl}]", "_");
        return propre.length() > 256 ? propre.substring(0, 256) + "…" : propre;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        summary = "Upload un document",
        description = "Upload un document avec validation, détection malware, analyse qualité, chiffrement AES-256-GCM et stockage MinIO. Limite: 10 requêtes/minute")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Document uploadé avec succès"),
        @ApiResponse(responseCode = "400", description = "Type de fichier invalide ou document de mauvaise qualité"),
        @ApiResponse(responseCode = "403", description = "Malware détecté ou accès non autorisé"),
        @ApiResponse(responseCode = "429", description = "Rate limit dépassé")
    })
    public Mono<DocumentUploadResponse> uploadDocument(
            @RequestPart("file") FilePart filePart,
            @RequestPart(value = "documentTypeCode") String documentTypeCode,
            @RequestPart(value = "documentNumber", required = false) String documentNumber,
            @RequestPart(value = "documentCategory", required = false) String documentCategory,
            @RequestPart(value = "expiryDate", required = false) String expiryDate,
            @RequestPart(value = "description", required = false) String description,
            ServerWebExchange exchange) {

        // Le nom de fichier est choisi par le client : on le NETTOIE avant de le
        // journaliser (injection CR/LF). documentTypeCode et documentCategory
        // sont aussi fournis par le client — même traitement.
        log.info("Upload request - file: {}, type: {}, number: {}, category: {}",
            nettoyerPourJournal(filePart.filename()), nettoyerPourJournal(documentTypeCode),
            nettoyerPourJournal(documentNumber), nettoyerPourJournal(documentCategory));

        String userId = exchange.getAttribute("userId");
        if (userId == null) {
            log.error("No userId found in exchange attributes");
            return Mono.error(new IllegalStateException("User ID not found"));
        }

        String roleStr = exchange.getAttribute("userRole");
        UserRole userRole = roleDuJeton(roleStr);

        String ipAddress = exchange.getRequest().getRemoteAddress() != null
            ? exchange.getRequest().getRemoteAddress().getAddress().getHostAddress()
            : "unknown";
        String userAgent = exchange.getRequest().getHeaders().getFirst("User-Agent");

        // Le `DocumentType.valueOf(documentTypeCode)` qui se trouvait ici a ete
        // RETIRE. C'etait le verrou de toute cette migration : il confrontait le
        // code a l'enumeration COMPILEE, si bien qu'un type cree par
        // POST /admin/document-types s'ecrivait bien en base et rendait 400 au
        // premier envoi. Seuls 5 codes sur 25 et 17 figuraient dans les deux
        // catalogues — un chauffeur ne pouvait pas fournir sa piece d'identite,
        // un supermarche aucun de ses quatre documents.
        //
        // La resolution appartient desormais a
        // DocumentTypeValidationService.resoudre, qui lit le catalogue et
        // confronte le type au role de l'appelant.

        DocumentUploadRequest request = DocumentUploadRequest.builder()
            .documentTypeCode(documentTypeCode)
            .userRole(userRole)
            .documentNumber(documentNumber)
            .documentCategory(documentCategory)
            .expiryDate(expiryDate != null ? java.time.LocalDate.parse(expiryDate) : null)
            .description(description)
            .build();

        // Resoudre le type contre le catalogue ET le role, puis valider les
        // champs obligatoires que sa configuration exige.
        return documentTypeValidationService.resoudre(documentTypeCode, userRole)
            .flatMap(type -> documentTypeValidationService
                .validateRequiredFields(documentTypeCode, request)
                .then(documentService.uploadDocument(
                    userId, userRole, type, filePart, request, ipAddress, userAgent)))
            .doOnSuccess(response -> log.info("Document uploaded - ID: {}", response.getDocumentId()))
            .doOnError(error -> log.error("Upload failed: {}", error.getMessage()));
    }

    @GetMapping("/download/{documentId}")
    public Mono<Flux<DataBuffer>> downloadDocument(
            @PathVariable String documentId,
            ServerWebExchange exchange) {

        String userId = exchange.getAttribute("userId");
        return documentService.downloadDocument(documentId, userId);
    }

    @GetMapping("/{documentId}")
    public Mono<DocumentDetailResponse> getDocumentDetails(
            @PathVariable String documentId,
            ServerWebExchange exchange) {

        String userId = exchange.getAttribute("userId");
        return documentService.getDocumentDetails(documentId, userId);
    }

    @GetMapping("/user/documents")
    public Flux<DocumentListResponse> getUserDocuments(ServerWebExchange exchange) {
        String userId = exchange.getAttribute("userId");
        return documentService.getUserDocuments(userId);
    }

    @GetMapping("/user/status")
    public Mono<UserDocumentStatusResponse> getUserDocumentStatus(
            @RequestParam(required = false) UserRole userRole,
            ServerWebExchange exchange) {

        String userId = exchange.getAttribute("userId");

        // Rôle effectif : celui du jeton, sauf si un administrateur a demandé un
        // rôle précis. Un non-admin ne peut pas lire les exigences d'un autre
        // rôle via ?userRole=. roleDuJeton() enveloppe déjà valueOf (plus de 500
        // sur un rôle inconnu).
        UserRole effectif = roleEffectif(userRole, roleDuJeton(exchange.getAttribute("userRole")));

        log.info("User {} fetching missing documents for role {}", userId, effectif);

        return documentRequirementService.getMissingDocuments(userId, effectif)
            .doOnSuccess(status -> log.info("Missing documents returned: {} pending", status.getPending()))
            .doOnError(error -> log.error("Failed to fetch missing documents: {}", error.getMessage()));
    }

    @GetMapping("/requirements")
    public Mono<UserDocumentStatusResponse> getDocumentRequirements(
            @RequestParam(required = false) UserRole userRole,
            ServerWebExchange exchange) {

        String userId = exchange.getAttribute("userId");

        // Même règle que /user/status : rôle du jeton, sauf administrateur. Voir
        // roleEffectif().
        UserRole effectif = roleEffectif(userRole, roleDuJeton(exchange.getAttribute("userRole")));

        log.info("User {} fetching document requirements for role {}", userId, effectif);

        return documentRequirementService.getUserDocumentStatus(userId, effectif)
            .doOnSuccess(status -> log.info("Document requirements returned for user {}", userId))
            .doOnError(error -> log.error("Failed to fetch requirements: {}", error.getMessage()));
    }

    @GetMapping("/vendeur/pieces")
    public Mono<com.restart.media_service.dto.response.StatutVendeurResponse> piecesVendeur(
            ServerWebExchange exchange) {
        String userId = exchange.getAttribute("userId");
        return documentRequirementService.statutVendeur(userId);
    }

    @DeleteMapping("/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> deleteDocument(
            @PathVariable String documentId,
            ServerWebExchange exchange) {

        String userId = exchange.getAttribute("userId");
        return documentService.deleteDocument(documentId, userId);
    }
}
