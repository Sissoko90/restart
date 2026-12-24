package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.FraisLivraisonResponse;
import com.restart.geo_service.service.ZoneService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Résolution du frais de livraison pour un appel de SERVICE À SERVICE.
 *
 * <h2>Pourquoi un jumeau interne de {@code /geo/livraison}</h2>
 *
 * Le chemin public {@code /geo/livraison} est consommé par le navigateur à
 * travers la passerelle (estimation affichée au passage en caisse) : il exige
 * un JWT. order-service, lui, appelle depuis le serveur, au moment où il FACTURE
 * le frais sur la commande — il n'a pas de JWT d'acheteur à présenter, et il ne
 * doit pas en fabriquer un.
 *
 * <p>{@code /internal/**} n'est routé par aucune passerelle (surface injoignable
 * depuis l'extérieur) et n'est autorisé que par le secret partagé, vérifié en
 * amont par {@code AutorisationInterne} ({@code SecurityConfig} le câble déjà,
 * en prévision de « zones/frais consommés par delivery/order »). D'où l'absence
 * de {@code @PreAuthorize} ici : l'autorisation est posée au niveau de la chaîne
 * de filtres, pas sur la méthode.
 *
 * <h2>Même calcul, une seule source de vérité</h2>
 *
 * On délègue au MÊME {@link ZoneService#resoudre} que le chemin public : le frais
 * affiché à l'acheteur et le frais facturé par order-service sortent du même
 * calcul. Deux implémentations divergeraient, et l'acheteur paierait un montant
 * différent de celui annoncé.
 */
@RestController
@RequestMapping("/internal/geo")
@RequiredArgsConstructor
public class InternalLivraisonController {

    private final ZoneService zoneService;

    /**
     * @param origineLat position de la boutique (origine). Facultative : sans
     *                   elle, les modes par distance retombent sur le forfait,
     *                   jamais sur zéro.
     */
    @GetMapping("/livraison")
    public Mono<FraisLivraisonResponse> frais(
            @RequestParam String paysCode,
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(required = false) Double origineLat,
            @RequestParam(required = false) Double origineLng) {
        return zoneService.resoudre(paysCode, lat, lng, origineLat, origineLng);
    }
}
