package com.restart.geo_service.config;

import com.restart.geo_service.dto.request.NiveauDemande;
import com.restart.geo_service.dto.request.OuvrirPaysRequest;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.service.PaysService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Sème le PREMIER pays (Mali) s'il est absent — comme DONNÉE, pas comme code :
 * c'est exactement ce qu'un admin ferait via {@code POST /geo/admin/pays}. Tout
 * autre pays s'ouvre de la même façon, sans redéploiement. Idempotent.
 *
 * <p>{@code @ConditionalOnProperty} (actif par défaut) permet de le DÉSACTIVER
 * en test ({@code app.seeders.enabled=false}) : ce runner écrit en base au
 * démarrage, or le test de contexte mocke les repositories — sans ce garde, il
 * ferait un NPE sur un dépôt mocké et empêcherait le contexte de démarrer.
 */
@Component
@ConditionalOnProperty(name = "app.seeders.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class PaysSeeder implements CommandLineRunner {

    private final PaysRepository pays;
    private final PaysService paysService;

    @Override
    public void run(String... args) {
        pays.existsById("ML")
                .flatMap(existe -> Boolean.TRUE.equals(existe)
                        ? Mono.empty()
                        : paysService.ouvrir(new OuvrirPaysRequest("ML", "Mali", "+223", "XOF",
                                List.of(
                                        new NiveauDemande("Région", true),
                                        new NiveauDemande("Cercle", true),
                                        new NiveauDemande("Commune", true),
                                        new NiveauDemande("Quartier", false))))
                        .doOnSuccess(p -> log.info("Pays Mali semé (donnée, pas code)"))
                        .then())
                .onErrorResume(e -> {
                    log.warn("Seed Mali ignoré ({})", e.toString());
                    return Mono.empty();
                })
                .subscribe();
    }
}
