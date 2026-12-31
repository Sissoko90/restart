package com.restart.payment_service.web;

import com.restart.payment_service.constant.PaymentConstants;
import com.restart.payment_service.dto.request.NotificationOrangeRequest;
import com.restart.payment_service.service.IPaiementService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Webhook de notification d'Orange Money.
 *
 * <h2>Pourquoi ce chemin est PUBLIC</h2>
 * Orange appelle depuis ses propres serveurs : il ne peut pas produire la signature
 * HMAC de la passerelle, ni porter un JWT. Comme {@code /sms/accuses}, ce chemin est
 * donc ouvert (déclaré dans la {@code SecurityConfig} du service ET exempté de
 * signature côté passerelle).
 *
 * <h2>Pourquoi c'est sûr malgré tout</h2>
 * L'authenticité ne repose pas sur le réseau mais sur le {@code notif_token} (secret
 * connu de nous seuls et d'Orange, reçu à l'initiation) — et surtout, on ne CONCLUT
 * jamais sur le corps reçu : le service reconfirme le statut réel via l'API de statut
 * d'Orange, qui fait foi. On répond toujours 200, sans rien révéler de l'existence ou
 * de l'état d'un paiement.
 */
@RestController
@RequestMapping(PaymentConstants.PUBLIC_BASE_PATH + "/orange")
@RequiredArgsConstructor
public class OrangeWebhookController {

    private final IPaiementService paiements;

    @PostMapping("/notif")
    public Mono<ResponseEntity<Void>> notifier(@RequestBody NotificationOrangeRequest notification) {
        return paiements.traiterNotification(notification)
                .thenReturn(ResponseEntity.ok().<Void>build());
    }
}
