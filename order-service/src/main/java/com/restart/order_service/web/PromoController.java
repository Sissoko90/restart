package com.restart.order_service.web;

import com.restart.order_service.constants.CheminsDesCommandes;
import com.restart.order_service.dto.response.PromoCodePublicResponse;
import com.restart.order_service.service.ServiceDePromo;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Les codes promo PUBLICS, pour l'accueil.
 *
 * <p>Lecture seule, sans compte : on ne montre que des codes deja approuves,
 * actifs, dans leur fenetre et marques « visibles a l'accueil ». Jamais le
 * compteur d'usage ni le plafond.
 *
 * <p>Rend un {@code Mono<List<...>>} et non un {@code Flux} : un flux de records
 * se serialise en tableau JSON correct, mais le piege de la serialisation d'un
 * {@code Flux<String>} a deja coute a ce depot — on garde la forme explicite.
 */
@RestController
@RequestMapping(CheminsDesCommandes.PROMOTIONS)
public class PromoController {

    private final ServiceDePromo promos;

    public PromoController(ServiceDePromo promos) {
        this.promos = promos;
    }

    @GetMapping("/publiques")
    public Mono<List<PromoCodePublicResponse>> publiques() {
        return promos.publiquesAccueil().collectList();
    }
}
