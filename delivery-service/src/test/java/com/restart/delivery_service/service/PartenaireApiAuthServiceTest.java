package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.PartenaireApiCredential;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.PartenaireApiCredentialRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L'authentification partenaire sur ses invariants : le secret n'est rendu qu'à
 * l'émission et jamais stocké en clair, la clé publique est un identifiant, et
 * un échec (secret faux, partenaire non recevable, entrée vide) rend un vide
 * indistinct — jamais un oui/non qui dirait POURQUOI.
 */
@DisplayName("PartenaireApiAuthService — émission et authentification")
class PartenaireApiAuthServiceTest {

    private PartenaireApiCredentialRepository credentials;
    private PartenaireRepository partenaires;
    private PartenaireApiAuthService service;

    private final UUID partenaireId = UUID.randomUUID();

    @BeforeEach
    void init() {
        credentials = mock(PartenaireApiCredentialRepository.class);
        partenaires = mock(PartenaireRepository.class);
        service = new PartenaireApiAuthService(credentials, partenaires);
    }

    private Partenaire recevable() {
        Partenaire p = new Partenaire();
        p.setId(partenaireId);
        p.setStatut(StatutPartenaire.APPROUVE);
        p.setActif(true);
        p.setAnonymiseLe(null);
        return p;
    }

    @Test
    @DisplayName("émettre rend un secret en clair UNE fois, stocke un hash distinct, clé préfixée pk_")
    void emissionRendLeSecretUneFois() {
        when(partenaires.findById(partenaireId)).thenReturn(Mono.just(recevable()));
        when(credentials.save(any())).thenAnswer(inv -> {
            PartenaireApiCredential c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            return Mono.just(c);
        });

        StepVerifier.create(service.emettre(partenaireId, "flotte Bamako"))
                .assertNext(e -> {
                    assertThat(e.secret()).isNotBlank();
                    assertThat(e.credential().getClePublique()).startsWith("pk_");
                    // Le dépôt ne garde QUE le hash : jamais le secret en clair.
                    assertThat(e.credential().getSecretHash()).isNotEqualTo(e.secret());
                    assertThat(e.credential().getSecretHash()).isNotBlank();
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("émettre pour un partenaire non recevable (EN_ATTENTE) rend un vide")
    void emissionRefuseePartenaireNonRecevable() {
        Partenaire enAttente = recevable();
        enAttente.setStatut(StatutPartenaire.EN_ATTENTE);
        when(partenaires.findById(partenaireId)).thenReturn(Mono.just(enAttente));

        StepVerifier.create(service.emettre(partenaireId, "x")).verifyComplete();
    }

    @Test
    @DisplayName("authentifier avec la bonne clé + le bon secret rend l'identifiant du partenaire")
    void authentificationReussie() {
        // Aller-retour : on émet pour obtenir un credential au hash cohérent,
        // puis on authentifie avec le secret rendu.
        AtomicReference<PartenaireApiCredential> stocke = new AtomicReference<>();
        when(partenaires.findById(partenaireId)).thenReturn(Mono.defer(() -> Mono.just(recevable())));
        when(credentials.save(any())).thenAnswer(inv -> {
            PartenaireApiCredential c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            stocke.set(c);
            return Mono.just(c);
        });

        PartenaireApiAuthService.Emission emission = service.emettre(partenaireId, "k").block();
        assertThat(emission).isNotNull();

        when(credentials.findByClePubliqueAndActifTrue(emission.credential().getClePublique()))
                .thenReturn(Mono.just(stocke.get()));

        StepVerifier.create(service.authentifier(emission.credential().getClePublique(), emission.secret()))
                .expectNext(partenaireId)
                .verifyComplete();
    }

    @Test
    @DisplayName("authentifier avec un secret faux rend un vide (hash ne correspond pas)")
    void authentificationSecretFaux() {
        AtomicReference<PartenaireApiCredential> stocke = new AtomicReference<>();
        when(partenaires.findById(partenaireId)).thenReturn(Mono.defer(() -> Mono.just(recevable())));
        when(credentials.save(any())).thenAnswer(inv -> {
            PartenaireApiCredential c = inv.getArgument(0);
            c.setId(UUID.randomUUID());
            stocke.set(c);
            return Mono.just(c);
        });

        PartenaireApiAuthService.Emission emission = service.emettre(partenaireId, "k").block();
        when(credentials.findByClePubliqueAndActifTrue(emission.credential().getClePublique()))
                .thenReturn(Mono.just(stocke.get()));

        StepVerifier.create(service.authentifier(emission.credential().getClePublique(), "mauvais-secret"))
                .verifyComplete();
    }

    @Test
    @DisplayName("authentifier avec une entrée vide rend un vide sans toucher le dépôt")
    void authentificationEntreeVide() {
        StepVerifier.create(service.authentifier(null, "s")).verifyComplete();
        StepVerifier.create(service.authentifier("pk_x", " ")).verifyComplete();
    }

    @Test
    @DisplayName("authentifier rend un vide si le partenaire n'est plus recevable (suspendu)")
    void authentificationPartenaireSuspendu() {
        // On émet d'abord pour obtenir un hash cohérent avec un secret connu.
        when(partenaires.findById(partenaireId)).thenReturn(Mono.just(recevable()));
        AtomicReference<PartenaireApiCredential> stocke = new AtomicReference<>();
        when(credentials.save(any())).thenAnswer(inv -> {
            PartenaireApiCredential cc = inv.getArgument(0);
            cc.setId(UUID.randomUUID());
            stocke.set(cc);
            return Mono.just(cc);
        });
        PartenaireApiAuthService.Emission emission = service.emettre(partenaireId, "k").block();

        // Désormais le partenaire est suspendu : l'authentification doit échouer
        // même avec une clé et un secret parfaitement valides.
        Partenaire suspendu = recevable();
        suspendu.setActif(false);
        when(partenaires.findById(partenaireId)).thenReturn(Mono.just(suspendu));
        when(credentials.findByClePubliqueAndActifTrue(emission.credential().getClePublique()))
                .thenReturn(Mono.just(stocke.get()));

        StepVerifier.create(service.authentifier(emission.credential().getClePublique(), emission.secret()))
                .verifyComplete();
    }
}
