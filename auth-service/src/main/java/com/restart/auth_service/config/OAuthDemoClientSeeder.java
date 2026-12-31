package com.restart.auth_service.config;

import com.restart.auth_service.entities.OAuthClient;
import com.restart.auth_service.repository.OAuthClientRepository;
import com.restart.auth_service.service.IMotDePasseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import reactor.core.publisher.Mono;

/**
 * Amorce le client OAuth2 de DÉMONSTRATION au démarrage.
 *
 * <h2>Pourquoi un seeder, et non un INSERT dans la migration</h2>
 *
 * Une migration Flyway s'exécute dans TOUS les environnements, production
 * comprise. Y insérer un client au secret connu et versionné ouvrirait une
 * porte dérobée permanente en prod. L'amorce vit donc ici, exactement comme
 * {@link SuperAdminSeeder} : gardée, idempotente, et <b>sans valeur par
 * défaut</b> — si {@code oauth2.demo-client.*} n'est pas configuré (cas de la
 * prod), aucun client n'est créé.
 *
 * <p>Le secret est haché par {@link IMotDePasseService} — le seul détenteur du
 * {@code PasswordEncoder} — et non en appel direct : inutile d'ajouter une
 * exception à {@code HachageHorsEventLoopTest}, et le hachage réactif s'ordonne
 * naturellement dans cette chaîne de démarrage.
 */
@Configuration
@ConditionalOnProperty(name = "app.seeders.enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class OAuthDemoClientSeeder {

    private final OAuthClientRepository clientRepository;
    private final IMotDePasseService motDePasseService;

    /**
     * Ordre 2 : après le SUPER_ADMIN (ordre 1). L'échec est journalisé puis
     * absorbé — le démarrage ne doit pas dépendre de la présence du client démo.
     */
    @Bean
    @Order(2)
    public ApplicationRunner oauthDemoClientApplicationRunner(OAuthDemoClientProperties properties) {
        return args -> semer(properties)
                .doOnError(e -> log.error("Amorce du client OAuth2 démo impossible : {}", e.getMessage()))
                .onErrorComplete()
                // La souscription déclenche réellement le travail : un Mono
                // construit puis abandonné n'exécute rien.
                .subscribe();
    }

    private Mono<Void> semer(OAuthDemoClientProperties properties) {
        if (!properties.estConfigure()) {
            log.info("Client OAuth2 démo non amorcé : oauth2.demo-client.client-id/secret "
                    + "absents (normal hors DEV — aucun client au secret connu en production).");
            return Mono.empty();
        }

        // Le résultat est transformé en BOOLÉEN avant de décider : un
        // switchIfEmpty après une branche qui se termine vide se déclencherait à
        // tort et recréerait le client à chaque démarrage. Même piège, même
        // parade que SuperAdminSeeder.
        return clientRepository.findByClientId(properties.getClientId())
                .flatMap(existant -> {
                    log.info("Client OAuth2 démo déjà présent ({})", properties.getClientId());
                    return Mono.just(Boolean.TRUE);
                })
                .defaultIfEmpty(Boolean.FALSE)
                .flatMap(existeDeja -> Boolean.TRUE.equals(existeDeja)
                        ? Mono.<Void>empty()
                        : creer(properties));
    }

    private Mono<Void> creer(OAuthDemoClientProperties properties) {
        return motDePasseService.chiffrer(properties.getSecret())
                .flatMap(empreinte -> {
                    OAuthClient client = new OAuthClient();
                    client.setClientId(properties.getClientId());
                    client.setClientSecretHash(empreinte);
                    client.setNom(properties.getNom());
                    client.setScopes(properties.getScopes());
                    client.setActif(true);
                    return clientRepository.save(client);
                })
                .doOnSuccess(c -> log.info("Client OAuth2 démo amorcé ({}, scopes : {})",
                        properties.getClientId(), properties.getScopes()))
                .then();
    }
}
