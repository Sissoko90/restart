package com.restart.payment_service.service;

import com.restart.payment_service.dto.request.InitierPaiementRequest;
import com.restart.payment_service.dto.request.NotificationOrangeRequest;
import com.restart.payment_service.dto.response.InitierPaiementResponse;
import com.restart.payment_service.dto.response.PaiementStatutResponse;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Orchestration d'un paiement : initiation (appelant de confiance), traitement
 * de la notification du fournisseur (webhook) et consultation de statut par le
 * propriétaire.
 *
 * <p>Règle de sécurité centrale : le statut n'est JAMAIS conclu sur la seule foi
 * d'un webhook. La notification ne fait que déclencher une vérification auprès du
 * fournisseur (API de statut), et c'est cette vérification qui fait foi.
 */
public interface IPaiementService {

    /**
     * Initie un paiement pour le compte d'un appelant de confiance (order-service
     * via {@code /internal}). Choisit le fournisseur (demandé s'il est actif, sinon
     * le défaut), valide le montant, persiste en INITIEE et renvoie l'URL de
     * paiement. Aucun secret dans la réponse.
     */
    Mono<InitierPaiementResponse> initier(InitierPaiementRequest demande);

    /**
     * Traite une notification du fournisseur (webhook public). Retrouve le paiement
     * par son {@code notif_token}, reconfirme le statut réel auprès du fournisseur,
     * et met à jour — de façon idempotente (un paiement déjà terminal n'est pas
     * retouché). Ne révèle rien à l'émetteur : complète en silence quel que soit
     * le cas.
     */
    Mono<Void> traiterNotification(NotificationOrangeRequest notification);

    /**
     * Consulte le statut d'un paiement, réservé à son propriétaire
     * ({@code utilisateurId}). Si le paiement n'est pas terminal, rafraîchit depuis
     * le fournisseur. Un paiement qui n'appartient pas au demandeur est traité comme
     * introuvable (pas de fuite d'existence).
     */
    Mono<PaiementStatutResponse> consulterStatut(UUID id, String utilisateurId);
}
