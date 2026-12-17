package com.restart.payment_service.web;

import com.restart.payment_service.constant.PaymentConstants;
import com.restart.payment_service.dto.response.FournisseurPublicResponse;
import com.restart.payment_service.service.IPolitiqueDePaiementService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * Surface utilisateur du paiement. V1 : lister les fournisseurs ACTIFS pour
 * l'écran de choix du moyen de paiement. L'initiation d'un paiement arrive en V2.
 */
@RestController
@RequestMapping(PaymentConstants.PUBLIC_BASE_PATH)
@RequiredArgsConstructor
@Tag(name = "Paiement", description = "Moyens de paiement disponibles")
public class PaymentController {

    private final IPolitiqueDePaiementService politique;

    @GetMapping("/providers")
    @Operation(summary = "Lister les moyens de paiement actifs")
    public Flux<FournisseurPublicResponse> actifs() {
        return politique.listerActifs();
    }
}
