package com.restart.payment_service.dto.request;

import com.restart.payment_service.enums.CodeFournisseur;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

/**
 * Demande d'initiation d'un paiement, émise par un appelant de CONFIANCE
 * (order-service, en service-à-service sur {@code /internal}). Le MONTANT vient
 * de cet appelant — JAMAIS du navigateur — pour qu'un montant falsifié soit
 * impossible.
 *
 * @param commandeId    référence opaque de la commande (pour corréler côté projet)
 * @param utilisateurId propriétaire (sert au contrôle d'accès de GET /payments/{id})
 * @param montant       montant à payer (> 0), fixé par l'appelant de confiance
 * @param devise        devise ISO (ex. XOF) ; défaut = celle du fournisseur
 * @param provider      fournisseur souhaité ; défaut = le fournisseur par défaut actif
 * @param lang          langue de la page de paiement (fr/en/ar ; ar→en chez Orange)
 */
public record InitierPaiementRequest(
        @NotBlank String commandeId,
        String utilisateurId,
        @NotNull @Positive BigDecimal montant,
        String devise,
        CodeFournisseur provider,
        String lang) {
}
