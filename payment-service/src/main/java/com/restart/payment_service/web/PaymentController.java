package com.restart.payment_service.web;

import com.restart.payment_service.constant.PaymentConstants;
import com.restart.payment_service.dto.response.FournisseurPublicResponse;
import com.restart.payment_service.dto.response.PaiementStatutResponse;
import com.restart.payment_service.service.IPaiementService;
import com.restart.payment_service.service.IPolitiqueDePaiementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Surface utilisateur du paiement : lister les moyens de paiement actifs et
 * consulter l'état d'un paiement dont on est le propriétaire.
 */
@RestController
@RequestMapping(PaymentConstants.PUBLIC_BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Paiement", description = "Moyens de paiement disponibles")
public class PaymentController {

    private final IPolitiqueDePaiementService politique;
    private final IPaiementService paiements;

    @GetMapping("/providers")
    @Operation(summary = "Lister les moyens de paiement actifs")
    public Flux<FournisseurPublicResponse> actifs() {
        return politique.listerActifs();
    }

    /**
     * Consulte le statut d'un paiement. Le propriétaire est lu dans le JETON
     * ({@code sub}), jamais dans la requête : un paiement d'autrui est traité comme
     * introuvable (pas de fuite). Si le paiement n'est pas terminal, le statut est
     * rafraîchi auprès du fournisseur (qui fait foi).
     */
    @GetMapping("/{id}")
    @Operation(summary = "Consulter le statut d'un de ses paiements")
    public Mono<PaiementStatutResponse> statut(@PathVariable UUID id) {
        return ReactiveSecurityContextHolder.getContext()
                .map(contexte -> contexte.getAuthentication())
                .map(Authentication::getName)
                .flatMap(utilisateurId -> paiements.consulterStatut(id, utilisateurId));
    }
}
