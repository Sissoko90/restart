package com.restart.payment_service.web;

import com.restart.payment_service.constant.PaymentConstants;
import com.restart.payment_service.dto.request.MajFournisseurRequest;
import com.restart.payment_service.dto.response.FournisseurResponse;
import com.restart.payment_service.service.IPolitiqueDePaiementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Administration des fournisseurs de paiement (rôle ADMIN) : activer/désactiver,
 * défaut, ordre, libellé, bornes de montant. Ne renvoie ni ne reçoit AUCUN secret.
 */
@RestController
@RequestMapping(PaymentConstants.ADMIN_BASE_PATH)
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Paiement Admin", description = "Gestion des fournisseurs de paiement")
public class AdminPaymentController {

    private final IPolitiqueDePaiementService politique;

    @GetMapping("/providers")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Lister tous les fournisseurs et leur état de configuration")
    public Flux<FournisseurResponse> lister() {
        return politique.listerTous();
    }

    @PutMapping("/providers/{code}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier la politique d'un fournisseur",
            description = "Activation refusée si les secrets du fournisseur ne sont pas configurés.")
    public Mono<FournisseurResponse> modifier(
            @PathVariable String code,
            @Valid @RequestBody MajFournisseurRequest demande) {
        return politique.majFournisseur(code, demande);
    }
}
