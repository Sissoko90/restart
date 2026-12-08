package com.restart.market_service.web;

import com.restart.market_service.dto.response.StatistiquesMarche;
import com.restart.market_service.service.StatistiquesMarcheService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Statistiques d'administration de la place de marché.
 *
 * <p>Sous {@code /admin/**}, réservé au rôle ADMIN par {@code SecurityConfig} ;
 * le {@code @PreAuthorize} double la règle. Atteint via la passerelle :
 * {@code /api/v1/admin/market/stats} est routé vers market-service.
 */
@RestController
@RequestMapping("/admin/market/stats")
@RequiredArgsConstructor
@Slf4j
public class AdminMarketStatsController {

    private final StatistiquesMarcheService statistiques;

    /**
     * Les chiffres « boutiques » : totaux et en-attente pour boutiques, articles
     * et avis, répartition des boutiques par statut, et la courbe des nouvelles
     * boutiques par jour.
     *
     * <p>{@code jours} borne la série : 1..365, ramené dans l'intervalle.
     *
     * <p>{@code GET /admin/market/stats?jours=30}
     */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<StatistiquesMarche> statistiques(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        log.debug("Admin - statistiques marché sur {} jours", fenetre);
        return statistiques.marche(fenetre);
    }
}
