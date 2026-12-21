package com.restart.auth_service.web;

import com.restart.auth_service.dto.ContexteDeSecurite;
import com.restart.auth_service.dto.request.CodeRequest;
import com.restart.auth_service.dto.response.DemandeExportResponse;
import com.restart.auth_service.dto.response.EtatExportResponse;
import com.restart.auth_service.service.IAccountExportService;
import com.restart.auth_service.util.AppelantAuthentifie;
import com.restart.auth_service.util.ReactiveRequestUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Exercice du droit d'accès (RGPD art. 15) : l'export de ses données.
 *
 * <p>Le pendant de {@link ErasureController}. Tout y est réservé à la personne
 * elle-même : demander son export, en suivre l'état, en obtenir le
 * téléchargement. L'orchestrateur vérifie l'appartenance de la demande à
 * l'appelant — une demande d'autrui est invisible, non refusée, pour ne pas
 * révéler quels identifiants existent.
 */
@RestController
@RequestMapping("/auth/export")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Export", description = "Droit d'accès aux données personnelles")
public class ExportController {

    private static final String MESSAGE_ENGAGE =
            "Votre export est en préparation. Revenez dans un instant pour le télécharger.";

    private final IAccountExportService exportService;

    /**
     * Demande l'export de ses propres données.
     *
     * <p>Retourne 202 et non 200 : l'archive n'est pas encore assemblée. Le
     * client suit l'état via {@code /{requestId}/status} jusqu'à PRET.
     */
    @PostMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Demander l'export de ses données personnelles",
            description = "Exige un code de second facteur si le compte a un TOTP actif "
                    + "(sinon la session suffit) ; le titulaire est notifié ; une seule "
                    + "demande en cours à la fois.")
    public Mono<ResponseEntity<DemandeExportResponse>> exporterMesDonnees(
            @RequestBody(required = false) CodeRequest corps, ServerWebExchange exchange) {
        ContexteDeSecurite contexte = ContexteDeSecurite.de(
                ReactiveRequestUtil.getClientIp(exchange),
                exchange.getRequest().getHeaders().getFirst(HttpHeaders.USER_AGENT));
        String code = corps == null ? null : corps.getCode();
        return AppelantAuthentifie.identifiant()
                .flatMap(subjectId -> {
                    log.info("Demande d'export par la personne elle-même : {}", subjectId);
                    return exportService.demanderExport(subjectId, subjectId, code, contexte);
                })
                .map(requestId -> ResponseEntity.accepted().body(
                        DemandeExportResponse.de(requestId.toString(), MESSAGE_ENGAGE)));
    }

    /** État d'avancement d'une demande, réservé à son porteur. */
    @GetMapping("/{requestId}/status")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Suivre l'avancement d'un export")
    public Mono<ResponseEntity<EtatExportResponse>> etat(@PathVariable String requestId) {
        return AppelantAuthentifie.identifiant()
                .flatMap(appelant -> exportService.etat(requestId, appelant))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }

    /**
     * Un lien de téléchargement frais, réservé au porteur, et seulement si
     * l'archive est prête.
     *
     * <p>On rend un lien signé (JSON {@code {url}}) plutôt qu'une redirection :
     * le client ouvre lui-même l'URL, qui pointe directement sur le stockage
     * d'objets (le binaire ne passe pas par la passerelle). Le lien est régénéré
     * à chaque appel, à échéance courte.
     */
    @GetMapping("/{requestId}/download")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Obtenir le lien de téléchargement de l'archive")
    public Mono<ResponseEntity<Map<String, String>>> telecharger(@PathVariable String requestId) {
        return AppelantAuthentifie.identifiant()
                .flatMap(appelant -> exportService.lienDeTelechargement(requestId, appelant))
                .map(url -> ResponseEntity.ok(Map.of("url", url)))
                .defaultIfEmpty(ResponseEntity.status(HttpStatus.NOT_FOUND).build());
    }
}
