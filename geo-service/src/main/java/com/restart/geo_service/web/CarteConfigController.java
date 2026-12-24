package com.restart.geo_service.web;

import com.restart.geo_service.dto.response.CarteConfigResponse;
import com.restart.geo_service.service.CarteConfigService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Configuration de fond de carte pour le frontend.
 *
 * <p>Le frontend demande ce bloc au montage de la carte et construit son style
 * MapLibre à partir des gabarits de tuiles renvoyés. Changer de fournisseur
 * (OSM, MapTiler, Google, proxy maison) est une affaire de configuration
 * serveur — aucune livraison frontend. Voir {@link CarteConfigService}.
 *
 * <p>Authentifié comme tout {@code /geo/**} derrière la passerelle : la carte ne
 * s'affiche que dans des parcours déjà connectés (passage en caisse, carnet
 * d'adresses). Les gabarits ne sont pas sensibles ; la clé du géocodeur, elle,
 * ne transite jamais ici (elle reste au serveur).
 */
@RestController
@RequestMapping("/geo/carte")
@RequiredArgsConstructor
@Tag(name = "Carte", description = "Fond de carte configurable (fournisseur de tuiles)")
public class CarteConfigController {

    private final CarteConfigService carteConfig;

    @GetMapping("/config")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Fond de carte actif",
            description = "Gabarits de tuiles (plan + satellite) et attributions du "
                    + "fournisseur configuré côté serveur.")
    public Mono<CarteConfigResponse> config() {
        return Mono.just(carteConfig.config());
    }
}
