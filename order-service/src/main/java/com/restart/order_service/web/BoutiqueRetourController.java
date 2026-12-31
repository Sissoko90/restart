package com.restart.order_service.web;

import com.restart.order_service.constants.CheminsDesCommandes;
import com.restart.order_service.dto.request.ObservationVendeurRequest;
import com.restart.order_service.dto.response.RetourResponse;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.security.ResolveurDePortee;
import com.restart.order_service.service.IRetourService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * Les retours vus par la boutique, dans son espace vendeur.
 *
 * <h2>Une voix, pas un veto</h2>
 *
 * La boutique ne DECIDE pas d'un retour — Sankadi arbitre, et un retour accepte
 * ne se refuse pas. Mais elle n'est plus aveugle : elle VOIT les retours de ses
 * commandes et peut deposer SA version (texte + preuves) tant que Sankadi n'a
 * pas tranche. C'est une piece d'arbitrage versee a Sankadi, pas un echange
 * direct avec l'acheteur, qui ne la voit pas.
 *
 * <h2>La boutique vient du jeton, jamais du chemin</h2>
 *
 * Comme {@link VendeurPromoController} : la boutique est celle du porteur, lue
 * par {@link ResolveurDePortee}. Un compte sans boutique recoit 404. Un chemin
 * portant un identifiant de boutique laisserait lire les dossiers d'une autre.
 */
@RestController
@RequestMapping(CheminsDesCommandes.BOUTIQUE_RETOURS)
public class BoutiqueRetourController {

    private final IRetourService retours;
    private final ResolveurDePortee portees;

    public BoutiqueRetourController(IRetourService retours, ResolveurDePortee portees) {
        this.retours = retours;
        this.portees = portees;
    }

    /** Les retours des commandes de ma boutique. Lecture seule. */
    @GetMapping
    public Mono<List<RetourResponse>> mesRetours() {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : retours.retoursDeLaBoutique(portee.boutiqueId()).collectList());
    }

    /**
     * Je depose ma version sur un retour de ma boutique.
     *
     * <p>Possible seulement tant que Sankadi n'a pas tranche. Ne change jamais
     * l'etat du retour : la boutique donne sa version, Sankadi decide.
     */
    @PostMapping("/{retourId}/observation")
    public Mono<RetourResponse> deposerMaVersion(@PathVariable UUID retourId,
                                                 @Valid @RequestBody ObservationVendeurRequest observation) {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : retours.deposerObservationVendeur(portee.boutiqueId(), retourId, observation));
    }
}
