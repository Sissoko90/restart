package com.restart.payment_service.service;

import com.restart.payment_service.dto.request.MajFournisseurRequest;
import com.restart.payment_service.dto.response.FournisseurPublicResponse;
import com.restart.payment_service.dto.response.FournisseurResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * La politique des fournisseurs : ce qui est activable/désactivable depuis
 * l'admin. AUCUN secret ne transite par ces méthodes.
 */
public interface IPolitiqueDePaiementService {

    /** Vue admin : tous les fournisseurs + leur état de configuration. */
    Flux<FournisseurResponse> listerTous();

    /** Vue utilisateur : les fournisseurs ACTIFS, pour l'écran de paiement. */
    Flux<FournisseurPublicResponse> listerActifs();

    /** Met à jour la politique d'un fournisseur (admin). */
    Mono<FournisseurResponse> majFournisseur(String code, MajFournisseurRequest demande);
}
