package com.restart.order_service.web;

import com.restart.order_service.constants.CheminsDesCommandes;
import com.restart.order_service.dto.request.CreationPromoRequest;
import com.restart.order_service.dto.request.MajPromoRequest;
import com.restart.order_service.dto.request.RefusDemandeRequest;
import com.restart.order_service.dto.response.PromoCodeResponse;
import com.restart.order_service.service.ServiceDePromo;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * La gestion des codes promo, cote Sankadi.
 *
 * <p>Gardee par {@code ROLE_ADMIN} : le chemin est sous {@code /admin/**}, que
 * la SecurityConfig d'order-service et la passerelle reservent a
 * l'administration. Aucun controle de role n'est donc refait ici.
 */
@RestController
@RequestMapping(CheminsDesCommandes.ADMIN_PROMOS)
public class AdminPromoController {

    private final ServiceDePromo promos;

    public AdminPromoController(ServiceDePromo promos) {
        this.promos = promos;
    }

    /** Tous les codes, du plus recent au plus ancien. */
    @GetMapping
    public Mono<List<PromoCodeResponse>> lister() {
        return promos.toutesPourAdmin().collectList();
    }

    /** Cree un code PLATEFORME, publie d'emblee. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Mono<PromoCodeResponse> creer(@Valid @RequestBody CreationPromoRequest demande) {
        return promos.creerParAdmin(demande);
    }

    /** Modifie un code existant (le code lui-meme n'est pas modifiable). */
    @PutMapping("/{id}")
    public Mono<PromoCodeResponse> modifier(@PathVariable UUID id,
                                            @Valid @RequestBody MajPromoRequest demande) {
        return promos.modifierParAdmin(id, demande);
    }

    /** Active ou desactive un code sans le supprimer. */
    @PutMapping("/{id}/actif/{actif}")
    public Mono<PromoCodeResponse> definirActif(@PathVariable UUID id, @PathVariable boolean actif) {
        return promos.definirActif(id, actif);
    }

    /** Supprime definitivement un code. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public Mono<Void> supprimer(@PathVariable UUID id) {
        return promos.supprimerParAdmin(id);
    }

    /** Approuve (publie) une demande de code d'une boutique. */
    @PostMapping("/{id}/approuver")
    public Mono<PromoCodeResponse> approuver(@PathVariable UUID id) {
        return promos.approuver(id);
    }

    /** Refuse une demande de code d'une boutique, avec un motif. */
    @PostMapping("/{id}/refuser")
    public Mono<PromoCodeResponse> refuser(@PathVariable UUID id,
                                           @Valid @RequestBody RefusDemandeRequest demande) {
        return promos.refuser(id, demande.motif());
    }
}
