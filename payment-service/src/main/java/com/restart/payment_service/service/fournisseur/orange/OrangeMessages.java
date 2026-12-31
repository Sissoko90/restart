package com.restart.payment_service.service.fournisseur.orange;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * Messages échangés avec Orange Web Pay (corps JSON). Regroupés ici pour que le
 * contrat avec l'opérateur soit lisible d'un coup. {@code @JsonIgnoreProperties}
 * sur les réponses : Orange peut ajouter des champs sans nous casser.
 */
public final class OrangeMessages {

    private OrangeMessages() {
    }

    /** Réponse du token OAuth (/oauth/v3/token). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") String expiresIn) {
    }

    /** Corps d'initialisation du web payment. */
    public record WebpaymentRequest(
            @JsonProperty("merchant_key") String merchantKey,
            @JsonProperty("currency") String currency,
            @JsonProperty("order_id") String orderId,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("return_url") String returnUrl,
            @JsonProperty("cancel_url") String cancelUrl,
            @JsonProperty("notif_url") String notifUrl,
            @JsonProperty("lang") String lang,
            @JsonProperty("reference") String reference) {
    }

    /** Réponse d'initialisation : pay_token, payment_url, notif_token. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WebpaymentResponse(
            @JsonProperty("status") Integer status,
            @JsonProperty("message") String message,
            @JsonProperty("pay_token") String payToken,
            @JsonProperty("payment_url") String paymentUrl,
            @JsonProperty("notif_token") String notifToken) {
    }

    /** Corps de consultation du statut. */
    public record StatusRequest(
            @JsonProperty("order_id") String orderId,
            @JsonProperty("amount") BigDecimal amount,
            @JsonProperty("pay_token") String payToken) {
    }

    /** Réponse de statut : INITIATED/PENDING/EXPIRED/SUCCESS/FAILED. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StatusResponse(
            @JsonProperty("status") String status,
            @JsonProperty("order_id") String orderId,
            @JsonProperty("txnid") String txnid) {
    }
}
