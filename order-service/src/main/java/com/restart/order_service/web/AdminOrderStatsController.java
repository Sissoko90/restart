package com.restart.order_service.web;

import com.restart.order_service.dto.response.StatistiquesCommandes;
import com.restart.order_service.service.StatistiquesCommandesService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Statistiques d'administration sur les commandes et les ventes.
 *
 * <p>Sous {@code /admin/**}, donc réservé au rôle ADMIN par
 * {@code SecurityConfig} ; le {@code @PreAuthorize} double la règle (méthode de
 * sécurité réactive activée). Atteint depuis la console via la passerelle :
 * {@code /api/v1/admin/orders/stats} est routé vers order-service sans
 * réécriture.
 */
@RestController
@RequestMapping("/admin/orders/stats")
@RequiredArgsConstructor
@Slf4j
public class AdminOrderStatsController {

    private final StatistiquesCommandesService statistiques;

    /**
     * Les chiffres « commandes et ventes » : total, en attente de paiement,
     * chiffre d'affaires livré, panier moyen, répartition par statut, et les
     * courbes commandes/jour et CA/jour.
     *
     * <p>{@code jours} borne les séries : au moins 1, au plus 365. Une valeur
     * hors bornes est ramenée dans l'intervalle, jamais refusée.
     *
     * <p>{@code GET /admin/orders/stats?jours=30}
     */
    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<StatistiquesCommandes> statistiques(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        log.debug("Admin - statistiques commandes sur {} jours", fenetre);
        return statistiques.commandes(fenetre);
    }
}
