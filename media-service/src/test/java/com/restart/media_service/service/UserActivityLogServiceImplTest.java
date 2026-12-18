package com.restart.media_service.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.media_service.entity.MediaAccessLog;
import com.restart.media_service.repository.MediaAccessLogRepository;
import com.restart.media_service.service.impl.GeoLocationCacheServiceImpl;
import com.restart.media_service.service.impl.UserActivityLogServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le journal d'activité utilisateur du média-service.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * Chaque méthode publique passe par la géolocalisation (en cache), écrit une
 * ligne de journal (logger dédié) puis, sauf pour l'échec de validation, une
 * ligne en base {@link MediaAccessLog}. Les points vérifiés :
 *
 * <ul>
 *   <li>le bon libellé d'action est persisté par chaque méthode ;</li>
 *   <li>le drapeau {@code suspicious} suit la géolocalisation (proxy/VPN/Tor)
 *       pour l'envoi, est forcé à {@code true} pour les incidents et accès non
 *       autorisés, et à {@code false} pour une revue ;</li>
 *   <li>{@code logValidationFailure} n'écrit <b>pas</b> en base ;</li>
 *   <li>l'analyse du User-Agent couvre ses branches (navigateur, OS, type) ;</li>
 *   <li>une sérialisation JSON qui échoue ne fait pas échouer l'opération.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("UserActivityLogServiceImpl — le journal d'activité")
class UserActivityLogServiceImplTest {

    private static final String USER = "user-1";
    private static final String DOC = "doc-1";
    private static final String IP = "41.223.10.5";
    private static final String UA_CHROME = "Mozilla/5.0 (Windows NT 10.0) Chrome/120.0";
    private static final String REQ = "req-xyz";

    @Mock private MediaAccessLogRepository accessLogRepository;
    @Mock private GeoLocationCacheServiceImpl geoLocationCacheService;

    private UserActivityLogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new UserActivityLogServiceImpl(
                accessLogRepository, geoLocationCacheService, new ObjectMapper());

        when(geoLocationCacheService.getLocationFromIpWithCache(anyString()))
                .thenReturn(Mono.just(geo(false, false, false)));
        when(accessLogRepository.save(any(MediaAccessLog.class)))
                .thenAnswer(i -> Mono.just(i.getArgument(0)));
    }

    /** Une géolocalisation plausible ; {@code city} et {@code isp} nuls comme GeoLite2. */
    private GeoLocationService.GeoLocationInfo geo(boolean proxy, boolean vpn, boolean tor) {
        return new GeoLocationService.GeoLocationInfo(
                IP, "Mali", "ML", null, "Bamako", null,
                12.6, -8.0, "Africa/Bamako", null, "Orange",
                "AS12345", proxy, vpn, tor, "cellular");
    }

    private MediaAccessLog capturerSauvegarde() {
        ArgumentCaptor<MediaAccessLog> c = ArgumentCaptor.forClass(MediaAccessLog.class);
        verify(accessLogRepository).save(c.capture());
        return c.getValue();
    }

    @Nested
    @DisplayName("Chaque méthode persiste le bon libellé d'action")
    class Actions {

        @Test
        @DisplayName("l'envoi persiste UPLOAD et reporte le drapeau suspicious de la géo")
        void envoi() {
            when(geoLocationCacheService.getLocationFromIpWithCache(anyString()))
                    .thenReturn(Mono.just(geo(true, false, false))); // proxy -> suspect

            StepVerifier.create(service.logDocumentUpload(
                    USER, DOC, "NATIONAL_ID", "piece.jpg", 1024L, IP, UA_CHROME, REQ,
                    Map.of("source", "mobile"))).verifyComplete();

            MediaAccessLog log = capturerSauvegarde();
            assertThat(log.getAction()).isEqualTo("UPLOAD");
            assertThat(log.getUserId()).isEqualTo(USER);
            assertThat(log.getMediaId()).isEqualTo(DOC);
            assertThat(log.getRequestId()).isEqualTo(REQ);
            assertThat(log.getSuspicious()).isTrue();
            assertThat(log.getGeolocation()).contains("Bamako");
        }

        @Test
        @DisplayName("l'envoi sans contexte additionnel passe aussi")
        void envoiSansContexte() {
            StepVerifier.create(service.logDocumentUpload(
                    USER, DOC, "NATIONAL_ID", "piece.jpg", 1024L, IP, UA_CHROME, REQ, null))
                    .verifyComplete();
            assertThat(capturerSauvegarde().getSuspicious()).isFalse();
        }

        @Test
        @DisplayName("le téléchargement persiste DOWNLOAD")
        void telechargement() {
            StepVerifier.create(service.logDocumentDownload(USER, DOC, IP, UA_CHROME, REQ))
                    .verifyComplete();
            assertThat(capturerSauvegarde().getAction()).isEqualTo("DOWNLOAD");
        }

        @Test
        @DisplayName("la suppression persiste DELETE")
        void suppression() {
            StepVerifier.create(service.logDocumentDeletion(
                    USER, DOC, "demande RGPD", IP, UA_CHROME, REQ)).verifyComplete();
            assertThat(capturerSauvegarde().getAction()).isEqualTo("DELETE");
        }

        @Test
        @DisplayName("la revue persiste l'action demandée et n'est jamais suspecte")
        void revue() {
            StepVerifier.create(service.logDocumentReview(
                    "admin-1", DOC, USER, "APPROVE", "conforme", IP, UA_CHROME, REQ))
                    .verifyComplete();
            MediaAccessLog log = capturerSauvegarde();
            assertThat(log.getAction()).isEqualTo("APPROVE");
            assertThat(log.getUserId()).isEqualTo("admin-1");
            assertThat(log.getSuspicious()).isFalse();
        }

        @Test
        @DisplayName("un incident de sécurité est toujours marqué suspect")
        void incident() {
            StepVerifier.create(service.logSecurityIncident(
                    USER, DOC, "MALWARE", "HIGH", "signature connue", IP, UA_CHROME, REQ))
                    .verifyComplete();
            MediaAccessLog log = capturerSauvegarde();
            assertThat(log.getAction()).isEqualTo("SECURITY_INCIDENT");
            assertThat(log.getSuspicious()).isTrue();
        }

        @Test
        @DisplayName("un accès non autorisé est toujours marqué suspect")
        void accesNonAutorise() {
            StepVerifier.create(service.logUnauthorizedAccess(
                    USER, DOC, "DOWNLOAD", IP, UA_CHROME, REQ)).verifyComplete();
            MediaAccessLog log = capturerSauvegarde();
            assertThat(log.getAction()).isEqualTo("UNAUTHORIZED_ACCESS");
            assertThat(log.getSuspicious()).isTrue();
        }
    }

    @Nested
    @DisplayName("Cas particuliers")
    class CasParticuliers {

        /** {@code logValidationFailure} journalise mais n'écrit rien en base. */
        @Test
        @DisplayName("un échec de validation ne persiste aucune ligne en base")
        void echecValidationSansBase() {
            StepVerifier.create(service.logValidationFailure(
                    USER, "NATIONAL_ID", "fichier trop lourd", IP, UA_CHROME, REQ))
                    .verifyComplete();
            verify(accessLogRepository, never()).save(any(MediaAccessLog.class));
        }

        /**
         * Une sérialisation qui échoue est avalée : l'opération se termine quand
         * même et la ligne en base est tout de même écrite.
         */
        @Test
        @DisplayName("une sérialisation JSON en échec n'interrompt pas l'opération")
        void serialisationEnEchec() throws JsonProcessingException {
            ObjectMapper mapperCapricieux = org.mockito.Mockito.mock(ObjectMapper.class);
            when(mapperCapricieux.writeValueAsString(any()))
                    .thenThrow(new JsonProcessingException("illisible") {});
            UserActivityLogServiceImpl s = new UserActivityLogServiceImpl(
                    accessLogRepository, geoLocationCacheService, mapperCapricieux);

            StepVerifier.create(s.logDocumentDownload(USER, DOC, IP, UA_CHROME, REQ))
                    .verifyComplete();
            verify(accessLogRepository).save(any(MediaAccessLog.class));
        }
    }

    @Nested
    @DisplayName("Analyse du User-Agent (branches navigateur / OS / type)")
    class AnalyseUserAgent {

        private void journaliser(String userAgent) {
            StepVerifier.create(service.logDocumentDownload(USER, DOC, IP, userAgent, REQ))
                    .verifyComplete();
        }

        @Test
        @DisplayName("null / vide / Firefox-Mac / Safari-Linux / Edge / Android / iPhone / autre")
        void toutesLesBranches() {
            journaliser(null);
            journaliser("");
            journaliser("Mozilla/5.0 (Macintosh; Intel Mac OS X) Firefox/120.0");
            journaliser("Mozilla/5.0 (X11; Linux x86_64) Safari/537.36");
            journaliser("Mozilla/5.0 (Windows NT 10.0) Edge/120.0");
            journaliser("Mozilla/5.0 (Linux; Android 13; Mobile) Chrome/120.0");
            journaliser("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)");
            journaliser("Mozilla/5.0 (iPad; CPU OS 17_0) Tablet");
            journaliser("un-agent-totalement-inconnu");
            // Neuf appels + le succès déjà couverts : save appelé 9 fois.
            verify(accessLogRepository, org.mockito.Mockito.times(9))
                    .save(any(MediaAccessLog.class));
        }
    }
}
