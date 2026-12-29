package com.restart.delivery_service.service;

import com.restart.delivery_service.client.ClientGeo;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.StatutValidation;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.AffectationRepository;
import com.restart.delivery_service.repository.ColisRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import com.restart.delivery_service.util.Distance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le bonus de proximité du dispatch : la seule logique du classement par distance
 * qui se teste sans Redis ni transaction. {@code bonusProximite} est pure et
 * statique exactement pour ça — le reste de {@code DispatchService} (offres,
 * verrou, machine à états) est couvert par le chemin d'intégration.
 */
@DisplayName("DispatchService — le bonus de proximité")
class DispatchServiceTest {

    private static final double POIDS = 120d;
    private static final double RAYON = 5_000d;
    private static final double EPS = 1e-9;

    @Nested
    @DisplayName("Le barème")
    class Bareme {

        @Test
        @DisplayName("au point de collecte : bonus plein")
        void auPointDeCollecte() {
            assertEquals(POIDS, DispatchService.bonusProximite(0d, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("à mi-rayon : la moitié du bonus")
        void aMiRayon() {
            assertEquals(POIDS / 2d, DispatchService.bonusProximite(RAYON / 2d, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("au rayon : bonus nul")
        void auRayon() {
            assertEquals(0d, DispatchService.bonusProximite(RAYON, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("au-delà du rayon : jamais négatif, reste nul")
        void auDela() {
            assertEquals(0d, DispatchService.bonusProximite(RAYON * 3d, RAYON, POIDS), EPS);
        }
    }

    @Nested
    @DisplayName("Les cas sans proximité")
    class SansProximite {

        @Test
        @DisplayName("distance inconnue (position non fraîche) : aucun bonus")
        void distanceInconnue() {
            assertEquals(0d, DispatchService.bonusProximite(null, RAYON, POIDS), EPS);
        }

        @Test
        @DisplayName("rayon nul ou négatif : aucun bonus (proximité désactivée)")
        void rayonNul() {
            assertEquals(0d, DispatchService.bonusProximite(100d, 0d, POIDS), EPS);
            assertEquals(0d, DispatchService.bonusProximite(100d, -1d, POIDS), EPS);
        }

        @Test
        @DisplayName("distance non finie (NaN, ±∞) : aucun bonus, jamais un score géant")
        void distanceNonFinie() {
            assertEquals(0d, DispatchService.bonusProximite(Double.NaN, RAYON, POIDS), EPS);
            assertEquals(0d, DispatchService.bonusProximite(Double.POSITIVE_INFINITY, RAYON, POIDS), EPS);
            assertEquals(0d, DispatchService.bonusProximite(Double.NEGATIVE_INFINITY, RAYON, POIDS), EPS);
        }
    }

    @Nested
    @DisplayName("La distance haversine reste finie")
    class Haversine {

        @Test
        @DisplayName("deux points antipodaux : une distance finie (pas de NaN par erreur flottante)")
        void antipodes() {
            double d = Distance.haversineMetres(0d, 0d, 0d, 180d);
            assertTrue(Double.isFinite(d), "la distance antipodale doit être finie");
            assertTrue(d > 0d, "et strictement positive");
        }

        @Test
        @DisplayName("point identique : distance nulle et finie")
        void memePoint() {
            double d = Distance.haversineMetres(12.6392, -7.9754, 12.6392, -7.9754);
            assertTrue(Double.isFinite(d));
            assertEquals(0d, d, 1e-6);
        }
    }

    @Test
    @DisplayName("un livreur plus proche a toujours un bonus supérieur")
    void monotonieDecroissante() {
        double proche = DispatchService.bonusProximite(500d, RAYON, POIDS);
        double loin = DispatchService.bonusProximite(3_000d, RAYON, POIDS);
        assertTrue(proche > loin, "500 m doit primer 3000 m");
    }

    @Nested
    @DisplayName("Le même barème sert le temps routier (minutes)")
    class TempsRoutier {

        private static final double RAYON_MIN = 20d;

        @Test
        @DisplayName("à mi-rayon de temps : la moitié du bonus")
        void aMiTemps() {
            assertEquals(POIDS / 2d, DispatchService.bonusProximite(RAYON_MIN / 2d, RAYON_MIN, POIDS), EPS);
        }

        @Test
        @DisplayName("un livreur à moins de minutes de route prime celui qui est plus loin")
        void plusCourtTempsPrime() {
            double court = DispatchService.bonusProximite(5d, RAYON_MIN, POIDS);
            double long_ = DispatchService.bonusProximite(15d, RAYON_MIN, POIDS);
            assertTrue(court > long_, "5 min de route doit primer 15 min");
        }
    }

    /**
     * La garde de VALIDATION sur le dispatch MANUEL : on n'offre pas une mission à
     * un livreur dont les pièces n'ont pas été validées par l'admin, même actif. Le
     * dispatch auto l'exclut déjà par sa requête {@code candidats} (filtrée VALIDE) ;
     * ce chemin manuel doit appliquer la même règle, sinon un dispatcheur
     * contournerait la validation en ciblant un livreur EN_ATTENTE / REJETE.
     */
    @Nested
    @DisplayName("offrirAuLivreur — refuse un livreur non validé")
    class GardeValidationLivreur {

        private final LivraisonRepository livraisons = mock(LivraisonRepository.class);
        private final AffectationRepository affectations = mock(AffectationRepository.class);
        private final LivreurRepository livreurs = mock(LivreurRepository.class);
        private final VehiculeRepository vehicules = mock(VehiculeRepository.class);
        private final PartenaireRepository partenaires = mock(PartenaireRepository.class);
        private final ColisRepository colis = mock(ColisRepository.class);
        private final MachineDeLivraison machine = mock(MachineDeLivraison.class);
        private final PositionLivreurService positions = mock(PositionLivreurService.class);
        private final ClientGeo geo = mock(ClientGeo.class);
        private final WebhookPartenaireService webhooks = mock(WebhookPartenaireService.class);

        private final DispatchService service = new DispatchService(
                livraisons, affectations, livreurs, vehicules, partenaires, colis, machine,
                positions, geo, webhooks, 900L, 5, 100d, 50d, 120d, 5000d, 20d, "v1");

        private Livraison missionPrete(UUID id) {
            Livraison m = new Livraison();
            m.setId(id);
            m.setStatut(StatutLivraison.PRETE_RETRAIT);
            return m;
        }

        private Livreur livreur(UUID id, StatutValidation statut) {
            Livreur l = new Livreur();
            l.setId(id);
            l.setActif(true);
            l.setStatutValidation(statut);
            return l;
        }

        private void verifieRefuseStatut(StatutValidation statut) {
            UUID deliveryId = UUID.randomUUID();
            UUID livreurId = UUID.randomUUID();
            when(livraisons.findById(deliveryId)).thenReturn(Mono.just(missionPrete(deliveryId)));
            when(livreurs.findById(livreurId)).thenReturn(Mono.just(livreur(livreurId, statut)));

            StepVerifier.create(service.offrirAuLivreur(deliveryId, livreurId, "admin-1"))
                    .expectErrorSatisfies(e -> assertThat(((DeliveryException) e).getStatusCode())
                            .isEqualTo(HttpStatus.CONFLICT))
                    .verify();

            // La garde coupe AVANT l'enregistrement de l'offre : aucune écriture.
            verify(affectations, never()).save(any());
        }

        @Test
        @DisplayName("livreur EN_ATTENTE : 409, pas d'offre")
        void refuseEnAttente() {
            verifieRefuseStatut(StatutValidation.EN_ATTENTE);
        }

        @Test
        @DisplayName("livreur REJETE : 409, pas d'offre")
        void refuseRejete() {
            verifieRefuseStatut(StatutValidation.REJETE);
        }
    }
}
