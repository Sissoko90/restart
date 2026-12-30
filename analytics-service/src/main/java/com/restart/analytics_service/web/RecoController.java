package com.restart.analytics_service.web;

import com.restart.analytics_service.dto.response.RecommandationResponse;
import com.restart.analytics_service.recommendation.RecoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Recommandation de popularite (incrément 1).
 *
 * <p>La passerelle rend {@code /reco/accueil} et {@code /reco/populaires}
 * lisibles en anonyme (patron {@code settings/banniere}) ; l'identite, quand elle
 * est presente, sert a la revalidation de visibilite cote market.
 *
 * <p>Desactivation de la personnalisation : parametre {@code personnaliser=false}
 * ou en-tete {@code X-Analytics-No-Perso: 1}. En incrément 1 la personnalisation
 * n'est pas encore active, mais le levier existe deja.
 */
@RestController
@RequestMapping("/reco")
@Tag(name = "Recommandation", description = "Populaires pre-calcules, revalides aupres de market.")
public class RecoController {

    private final RecoService reco;

    public RecoController(RecoService reco) {
        this.reco = reco;
    }

    @GetMapping("/accueil")
    @Operation(summary = "Rail de produits populaires pour l'accueil")
    public Mono<RecommandationResponse> accueil(
            @AuthenticationPrincipal String authUserId,
            @RequestParam(value = "personnaliser", defaultValue = "true") boolean personnaliser,
            @RequestHeader(value = "X-Analytics-No-Perso", required = false) String sansPerso) {
        boolean perso = personnaliser && sansPerso == null;
        return reco.accueil(authUserId, perso);
    }

    @GetMapping("/populaires")
    @Operation(summary = "Produits populaires, filtrables par categorie et/ou zone")
    public Mono<RecommandationResponse> populaires(
            @AuthenticationPrincipal String authUserId,
            @RequestParam(value = "categorie", required = false) String categorie,
            @RequestParam(value = "zone", required = false) String zone) {
        return reco.populaires(authUserId, categorie, zone);
    }
}
