package com.restart.payment_service.web;

import com.restart.payment_service.dto.request.InitierPaiementRequest;
import com.restart.payment_service.dto.response.InitierPaiementResponse;
import com.restart.payment_service.service.IPaiementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Initiation d'un paiement, réservée à un appelant de CONFIANCE (order-service).
 *
 * <h2>Pourquoi {@code /internal}</h2>
 * Aucune passerelle ne route {@code /internal/**} : injoignable de l'extérieur. La
 * chaîne de sécurité y applique {@code AutorisationInterne} (secret partagé) après
 * que {@code GatewayAccessWebFilter} a constaté l'origine réseau privée. Trois
 * contrôles — routage, réseau, secret — dont aucun ne suffit seul.
 *
 * <h2>Pourquoi le montant n'arrive pas du navigateur</h2>
 * Le montant est porté par cet appelant de confiance, qui le tient de la commande
 * qu'il a lui-même figée. Un montant soumis par le client serait falsifiable.
 */
@RestController
@RequestMapping("/internal/payments")
@RequiredArgsConstructor
public class InternalPaymentController {

    private final IPaiementService paiements;

    @PostMapping
    public Mono<InitierPaiementResponse> initier(@Valid @RequestBody InitierPaiementRequest demande) {
        return paiements.initier(demande);
    }
}
