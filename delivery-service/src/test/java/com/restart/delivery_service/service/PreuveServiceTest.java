package com.restart.delivery_service.service;

import com.restart.delivery_service.client.ClientNotification;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.Livreur;
import com.restart.delivery_service.entities.Preuve;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.TypePreuve;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PreuveRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La preuve de remise (OTP), mise à l'épreuve sur ses deux garanties de sécurité.
 *
 * <h2>1. La portée (IDOR)</h2>
 *
 * Un livreur ne doit pouvoir agir que sur SA course. Démarrer, faire renvoyer le
 * code ou saisir l'OTP sur la mission d'un autre doit répondre 404 (ne pas même
 * révéler que la mission existe). Le contrôle vit dans {@code chargerEnPortee}.
 *
 * <h2>2. Le plafond anti-forçage</h2>
 *
 * Une tentative est RÉSERVÉE avant la comparaison du code, par une écriture qui
 * s'engage seule (hors transaction). Un code faux laisse donc la tentative
 * consommée : c'est ce qui empêche le forçage illimité. Ce test fige précisément
 * ce comportement — la régression qu'une revue de sécurité avait signalée.
 */
@DisplayName("PreuveService — portée (IDOR) et plafond anti-forçage de l'OTP")
class PreuveServiceTest {

    private static final int PLAFOND = 5;

    private LivraisonRepository livraisons;
    private PreuveRepository preuves;
    private LivreurRepository livreurs;
    private MachineDeLivraison machine;
    private ClientNotification notifications;
    private PreuveService service;

    private UUID deliveryId;
    private UUID livreurId;

    @BeforeEach
    void preparer() {
        livraisons = mock(LivraisonRepository.class);
        preuves = mock(PreuveRepository.class);
        livreurs = mock(LivreurRepository.class);
        machine = mock(MachineDeLivraison.class);
        notifications = mock(ClientNotification.class);
        service = new PreuveService(livraisons, preuves, livreurs, machine, notifications,
                6, 120, PLAFOND);

        deliveryId = UUID.randomUUID();
        livreurId = UUID.randomUUID();
    }

    /** Une mission EN_LIVRAISON affectée au livreur {@code livreurId}. */
    private Livraison missionEnLivraison() {
        Livraison m = new Livraison();
        m.setId(deliveryId);
        m.setStatut(StatutLivraison.EN_LIVRAISON);
        m.setLivreurId(livreurId);
        m.setReferenceUnique("DLV-TEST-1");
        return m;
    }

    private Livreur livreurDont(String authUserId) {
        Livreur l = new Livreur();
        l.setId(livreurId);
        l.setAuthUserId(authUserId);
        return l;
    }

    private Preuve preuveOuverteAvecHash(String hash) {
        Preuve p = new Preuve();
        p.setId(UUID.randomUUID());
        p.setDeliveryId(deliveryId);
        p.setType(TypePreuve.OTP);
        p.setCodeHash(hash);
        p.setValidee(false);
        p.setExpireLe(LocalDateTime.now().plusMinutes(30));
        return p;
    }

    private void assert404(Throwable e) {
        assertThat(e).isInstanceOf(DeliveryException.class);
        assertThat(((DeliveryException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Nested
    @DisplayName("La portée : un livreur non affecté ne voit rien (404)")
    class Portee {

        /** Le livreur affecté est "titulaire" ; "intrus" demande l'action. */
        private void missionAUnAutreLivreur() {
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(missionEnLivraison()));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
        }

        @Test
        @DisplayName("démarrer la course d'un autre → 404")
        void demarrerHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.demarrerLivraison(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("faire renvoyer le code d'un autre → 404")
        void renvoyerHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.renvoyerCode(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
        }

        @Test
        @DisplayName("saisir l'OTP sur la course d'un autre → 404, et aucune tentative consommée")
        void remettreHorsPortee() {
            missionAUnAutreLivreur();
            StepVerifier.create(service.verifierEtRemettre(deliveryId, "123456", "intrus",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
            // On n'atteint même pas la preuve : pas de réservation de tentative.
            verify(preuves, never()).reserverTentative(any(), anyInt());
        }

        @Test
        @DisplayName("une mission non encore affectée → 404 (livreurId nul)")
        void missionNonAffectee() {
            Livraison sansLivreur = missionEnLivraison();
            sansLivreur.setLivreurId(null);
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(sansLivreur));

            StepVerifier.create(service.demarrerLivraison(deliveryId, "intrus", RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> assert404(e))
                    .verify();
        }
    }

    @Nested
    @DisplayName("Le plafond : un code faux consomme une tentative")
    class Plafond {

        private void missionAuTitulaire() {
            when(livraisons.findById(eq(deliveryId))).thenReturn(Mono.just(missionEnLivraison()));
            when(livreurs.findById(eq(livreurId))).thenReturn(Mono.just(livreurDont("titulaire")));
        }

        /**
         * LE cœur du test : un code faux doit (1) RÉSERVER une tentative — l'appel
         * à {@code reserverTentative} prouve que l'incrément s'engage — et (2)
         * échouer en 422, sans faire avancer la mission ni valider la preuve.
         *
         * <p>C'est la régression qu'une revue de sécurité avait signalée : quand la
         * vérification était {@code @Transactional}, lever l'erreur annulait
         * l'incrément (rollback) et le forçage devenait illimité.
         */
        @Test
        @DisplayName("un code faux réserve la tentative PUIS refuse en 422")
        void codeFauxConsommeUneTentative() {
            missionAuTitulaire();
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash("empreinte-qui-ne-matche-pas")));
            // La réservation réussit (il reste des tentatives sous le plafond).
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(1));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "000000", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> {
                        assertThat(e).isInstanceOf(DeliveryException.class);
                        assertThat(((DeliveryException) e).getStatusCode())
                                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    })
                    .verify();

            // La tentative a bien été réservée (l'incrément s'est engagé)...
            verify(preuves).reserverTentative(any(UUID.class), eq(PLAFOND));
            // ...et le code faux n'a NI fait avancer la mission NI validé la preuve.
            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
            verify(preuves, never()).marquerValidee(any());
        }

        @Test
        @DisplayName("plafond atteint (réservation = 0) → verrou en 409")
        void plafondAtteintVerrouille() {
            missionAuTitulaire();
            when(preuves.findByDeliveryIdAndType(eq(deliveryId), eq(TypePreuve.OTP)))
                    .thenReturn(Mono.just(preuveOuverteAvecHash("peu-importe")));
            when(preuves.reserverTentative(any(UUID.class), eq(PLAFOND))).thenReturn(Mono.just(0));

            StepVerifier.create(service.verifierEtRemettre(deliveryId, "000000", "titulaire",
                            RoleDeTransition.LIVREUR))
                    .expectErrorSatisfies(e -> {
                        assertThat(e).isInstanceOf(DeliveryException.class);
                        assertThat(((DeliveryException) e).getStatusCode())
                                .isEqualTo(HttpStatus.CONFLICT);
                    })
                    .verify();

            verify(machine, never()).faireAvancer(any(), any(), any(), any(), any());
        }
    }
}
