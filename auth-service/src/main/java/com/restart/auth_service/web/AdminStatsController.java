package com.restart.auth_service.web;

import com.restart.auth_service.dto.response.StatistiquesUtilisateurs;
import com.restart.auth_service.service.StatistiquesService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Statistiques d'administration sur les comptes.
 *
 * <h2>Sécurité : les deux, comme le reste de l'administration</h2>
 *
 * La règle {@code /admin/**} de {@code SecurityConfig} exige déjà le rôle ADMIN,
 * et le {@code @PreAuthorize} la double — ce dépôt a trouvé des
 * {@code @PreAuthorize} inertes faute de {@code @EnableReactiveMethodSecurity},
 * depuis en place. L'annotation ne remplace pas la règle de chemin, elle s'y
 * ajoute.
 *
 * <p>Atteint depuis la console via la passerelle : {@code /api/v1/auth-admin/stats/**}
 * est réécrit en {@code /admin/stats/**}.
 */
@RestController
@RequestMapping("/admin/stats")
@RequiredArgsConstructor
@Slf4j
public class AdminStatsController {

    private final StatistiquesService statistiques;

    /**
     * Les chiffres du tableau de bord : totaux par statut, par rôle, 2FA,
     * vérifications, et la courbe d'inscriptions sur une fenêtre.
     *
     * <p>{@code jours} borne la fenêtre des séries et des « récents » : au moins
     * 1, au plus 365. Une valeur hors bornes est ramenée dans l'intervalle
     * plutôt que refusée — un tableau de bord ne doit pas casser sur un
     * paramètre d'URL maladroit.
     *
     * <p>{@code GET /admin/stats/utilisateurs?jours=30}
     */
    @GetMapping("/utilisateurs")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<StatistiquesUtilisateurs> utilisateurs(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        log.debug("Admin - statistiques utilisateurs sur {} jours", fenetre);
        return statistiques.utilisateurs(fenetre);
    }

    /**
     * Les zones (pays) à plus forte inscription et connexion sur la fenêtre,
     * agrégées depuis {@code authentication_logs} (localisation posée par le
     * gateway via MaxMind). {@code localisationDisponible=false} signale le cas
     * où rien n'est géolocalisé (local : MaxMind ne résout pas les IP privées).
     *
     * <p>{@code GET /admin/stats/zones?jours=30}
     */
    @GetMapping("/zones")
    @PreAuthorize("hasRole('ADMIN')")
    public Mono<com.restart.auth_service.dto.response.StatistiquesZones> zones(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        log.debug("Admin - statistiques par zone sur {} jours", fenetre);
        return statistiques.zones(fenetre);
    }
}
