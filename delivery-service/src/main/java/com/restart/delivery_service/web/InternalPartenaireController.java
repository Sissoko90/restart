package com.restart.delivery_service.web;

import com.restart.delivery_service.repository.PartenaireRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Ce que delivery-service sait d'un compte, pour un autre service.
 *
 * <h2>Pourquoi cet endpoint existe</h2>
 *
 * Le garde-fou est BIDIRECTIONNEL et son autorité est le serveur : un compte
 * boutique ne devient pas partenaire logistique, et un partenaire logistique
 * n'ouvre pas de boutique. market-service détient la boutique ; delivery-service
 * détient l'adhésion partenaire. Chacun doit donc pouvoir demander à l'autre.
 * delivery interroge market via {@code /internal/market/comptes/{id}/portee} ;
 * market interroge delivery ICI.
 *
 * <h2>Sous {@code /internal}, jamais par la passerelle</h2>
 *
 * Protégé par {@code AutorisationInterne} (en-tête {@code X-Internal-Secret}) —
 * {@code /internal/**} n'est pas routé par la passerelle. Lecture sans effet de
 * bord, rejouable : un GET, l'identifiant dans la requête.
 */
@RestController
@RequestMapping("/internal/deliveries/partenaires")
public class InternalPartenaireController {

    private final PartenaireRepository partenaires;

    public InternalPartenaireController(PartenaireRepository partenaires) {
        this.partenaires = partenaires;
    }

    /**
     * Ce compte tient-il une adhésion partenaire VIVANTE (EN_ATTENTE ou APPROUVE,
     * non effacée) ? Une adhésion en attente compte : on n'autorise pas l'ouverture
     * d'une boutique à qui a une candidature partenaire en cours. Un dossier REFUSE
     * ou un compte effacé rend {@code false} — le compte est de nouveau libre.
     */
    @GetMapping("/existe")
    public Mono<PartenaireExistence> existe(@RequestParam String authUserId) {
        return partenaires.existeAdhesionVivante(authUserId)
                .map(existe -> new PartenaireExistence(Boolean.TRUE.equals(existe)));
    }

    /** Réponse explicite (jamais un booléen nu) : {@code {"partenaire": true|false}}. */
    public record PartenaireExistence(boolean partenaire) {
    }
}
