package com.restart.payment_service.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Corps de la notification POST envoyée par Orange sur notre {@code notif_url}.
 *
 * <p>{@code notifToken} doit correspondre à celui reçu à l'initiation — première
 * barrière d'authenticité. Mais on ne s'y fie PAS seul : le statut réel est
 * reconfirmé via l'API Status d'Orange avant de conclure (un notif_token peut
 * fuiter). {@code status} n'est donc qu'indicatif.
 */
public record NotificationOrangeRequest(
        @JsonProperty("status") String status,
        @JsonProperty("notif_token") String notifToken,
        @JsonProperty("txnid") String txnid) {
}
