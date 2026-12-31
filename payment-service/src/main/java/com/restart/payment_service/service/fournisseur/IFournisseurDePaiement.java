package com.restart.payment_service.service.fournisseur;

import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.enums.StatutPaiement;
import reactor.core.publisher.Mono;

/**
 * Contrat d'un fournisseur de paiement (Orange Money, Moov, Stripe...).
 *
 * <p>V1 : interface seule. Les implémentations (appels réseau, webhooks,
 * vérification de statut) arrivent en V2 — une par fournisseur, enregistrée
 * par son {@link #code()}. Le sélecteur choisira l'implémentation selon le
 * fournisseur demandé/actif.
 */
public interface IFournisseurDePaiement {

    /** Le fournisseur que cette implémentation sert. */
    CodeFournisseur code();

    /**
     * Initie un paiement chez le fournisseur et renvoie le {@link Payment}
     * enrichi (pay_token, payment_url, notif_token, statut INITIEE).
     */
    Mono<Payment> initier(Payment paiement);

    /** Consulte le statut réel chez le fournisseur (API de statut). */
    Mono<StatutPaiement> verifierStatut(Payment paiement);
}
