package com.restart.market_service.web;

import com.restart.market_service.dto.response.BoutiquePickupResponse;
import com.restart.market_service.service.IStockInterne;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La fiche de COLLECTE d'une boutique, pour delivery-service.
 *
 * <h2>Pourquoi {@code /internal}, et un contrôleur à part</h2>
 *
 * Aucune passerelle ne route {@code /internal/**} : c'est ce qui le rend
 * injoignable de l'extérieur. {@code GatewayAccessWebFilter} (réseau privé) et
 * {@code AutorisationInterne} (secret partagé) s'y ajoutent — trois contrôles,
 * aucun suffisant seul. Un contrôleur distinct, un préfixe propre, comme pour le
 * stock et les comptes : ce n'est ni l'un ni l'autre, c'est de la logistique.
 *
 * <h2>Un GET</h2>
 *
 * Un seul identifiant, qui tient dans l'URL, et une lecture sans effet de bord
 * donc rejouable. delivery l'appelle à la création d'une livraison pour savoir
 * OÙ aller chercher le colis — il reprend l'instantané, il ne surveille pas la
 * fiche.
 */
@RestController
@RequestMapping("/internal/market/boutiques")
public class InternalBoutiqueController {

    private final IStockInterne service;

    public InternalBoutiqueController(IStockInterne service) {
        this.service = service;
    }

    /**
     * Le lieu de collecte d'une boutique.
     *
     * <p>404 si la boutique n'existe pas. En revanche, une boutique sans
     * coordonnées GPS renvoie bien un 200 avec {@code latitude}/{@code
     * longitude} nuls : le vendeur n'a pas encore posé son point, ce n'est pas
     * une erreur, et delivery complétera au dispatch.
     */
    @GetMapping("/{boutiqueId}")
    public Mono<ResponseEntity<BoutiquePickupResponse>> collecte(
            @PathVariable UUID boutiqueId) {
        return service.collecteDeBoutique(boutiqueId).map(ResponseEntity::ok);
    }
}
