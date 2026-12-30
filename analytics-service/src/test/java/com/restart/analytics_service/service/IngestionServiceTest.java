package com.restart.analytics_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.analytics_service.client.ClientSettingConsentement;
import com.restart.analytics_service.dto.request.EvenementRequest;
import com.restart.analytics_service.entities.EvenementAnalytique;
import com.restart.analytics_service.eventcatalog.CatalogueEvenements;
import com.restart.analytics_service.eventcatalog.TypeEvenement;
import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le gate de consentement decide si un evenement est conserve.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * La regle RGPD de l'ingestion : un evenement comportemental n'est stocke QUE si
 * la finalite {@code analytics} est accordee. Un refus (ou une incertitude, que
 * le client traduit deja en {@code false}) ne doit RIEN ecrire — et le fait que
 * {@code save} ne soit jamais appele est la seule preuve qui tienne : un test qui
 * se contenterait du booleen rendu ne verrait pas une ecriture faite « au cas ou ».
 */
class IngestionServiceTest {

    private final CatalogueEvenements catalogue = mock(CatalogueEvenements.class);
    private final PseudonymisationService pseudo = mock(PseudonymisationService.class);
    private final ClientSettingConsentement consentement = mock(ClientSettingConsentement.class);
    private final EvenementAnalytiqueRepository evenements = mock(EvenementAnalytiqueRepository.class);

    private final IngestionService service = new IngestionService(
            catalogue, pseudo, consentement, evenements, new ObjectMapper());

    private EvenementRequest unEvenement() {
        return new EvenementRequest(
                "ProductViewed", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "bamako", "sess-1", null, null);
    }

    @Test
    @DisplayName("consentement refuse : rien n'est stocke, et ingerer rend false")
    void consentementRefuseNeStockeRien() {
        EvenementRequest req = unEvenement();
        when(catalogue.valider(req)).thenReturn(TypeEvenement.PRODUCT_VIEWED);
        when(consentement.analytiqueAccorde("u1")).thenReturn(Mono.just(false));

        StepVerifier.create(service.ingerer(req, "u1"))
                .expectNext(false)
                .verifyComplete();

        verify(evenements, never()).save(any());
    }

    @Test
    @DisplayName("consentement accorde : l'evenement est stocke, et ingerer rend true")
    void consentementAccordeStocke() {
        EvenementRequest req = unEvenement();
        when(catalogue.valider(req)).thenReturn(TypeEvenement.PRODUCT_VIEWED);
        when(consentement.analytiqueAccorde("u1")).thenReturn(Mono.just(true));
        when(pseudo.pseudonymiser("u1")).thenReturn("pseudo-1");
        when(evenements.save(any(EvenementAnalytique.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        StepVerifier.create(service.ingerer(req, "u1"))
                .expectNext(true)
                .verifyComplete();

        verify(evenements).save(any(EvenementAnalytique.class));
    }

    @Test
    @DisplayName("un horodatage client dans le futur est ramene a l'instant serveur")
    void horodatageFuturEstRamene() {
        // Horodatage client post-date d'un an : sans borne, l'evenement resterait
        // « frais » bien au-dela de la fenetre de popularite.
        Instant futur = Instant.now().plus(365, ChronoUnit.DAYS);
        EvenementRequest req = new EvenementRequest(
                "ProductViewed", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "bamako", "sess-1", futur, null);
        when(catalogue.valider(req)).thenReturn(TypeEvenement.PRODUCT_VIEWED);
        when(consentement.analytiqueAccorde("u1")).thenReturn(Mono.just(true));
        when(pseudo.pseudonymiser("u1")).thenReturn("pseudo-1");
        when(evenements.save(any(EvenementAnalytique.class)))
                .thenAnswer(invocation -> Mono.just(invocation.getArgument(0)));

        LocalDateTime avant = LocalDateTime.now(ZoneOffset.UTC);
        service.ingerer(req, "u1").block();

        var capture = ArgumentCaptor.forClass(EvenementAnalytique.class);
        verify(evenements).save(capture.capture());
        LocalDateTime stocke = capture.getValue().getOccurredAt();
        assertThat(stocke)
                .withFailMessage("""
                        L'horodatage client futur a ete stocke tel quel : %s

                        Il n'est pas fiable et pilote la fenetre de popularite. Un \
                        client consentant pourrait post-dater pour peser indefiniment \
                        sur le classement. Le futur doit etre ramene a l'instant serveur.""", stocke)
                .isBeforeOrEqualTo(LocalDateTime.now(ZoneOffset.UTC).plusSeconds(1))
                .isAfterOrEqualTo(avant.minusSeconds(5));
    }
}
