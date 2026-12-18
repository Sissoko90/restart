package com.restart.order_service.service;

import com.restart.order_service.entities.PromoCode;
import com.restart.order_service.enums.PorteePromo;
import com.restart.order_service.enums.StatutPromo;
import com.restart.order_service.enums.TypePromo;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.repository.PromoCodeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le moteur de codes promo, cote calcul.
 *
 * <p>Ce test fixe les regles d'ARGENT : combien de remise, et comment elle se
 * repartit sur les commandes d'un panier. Une erreur ici facture un mauvais
 * montant a un vrai acheteur, ou prive une boutique de son du.
 */
@DisplayName("ServiceDePromo")
class ServiceDePromoTest {

    private PromoCodeRepository codes;
    private ServiceDePromo service;

    private static final UUID BOUTIQUE_A = UUID.randomUUID();
    private static final UUID BOUTIQUE_B = UUID.randomUUID();
    /** Devise unique des paniers de test. */
    private static final Map<UUID, String> XOF =
            Map.of(BOUTIQUE_A, "XOF", BOUTIQUE_B, "XOF");

    @BeforeEach
    void preparer() {
        codes = mock(PromoCodeRepository.class);
        service = new ServiceDePromo(codes);
    }

    private static PromoCode code(TypePromo type, long valeur) {
        PromoCode c = new PromoCode();
        c.setId(UUID.randomUUID());
        c.setCode("RESTART");
        c.setPortee(PorteePromo.PLATEFORME);
        c.setType(type);
        c.setValeur(valeur);
        c.setMontantMin(0L);
        c.setActif(true);
        c.setStatut(StatutPromo.APPROUVE);
        // Devise posee pour tous : ignoree pour un POURCENT, exigee pour un FIXE.
        c.setDevise("XOF");
        return c;
    }

    @Nested
    @DisplayName("Le calcul de la remise")
    class Calcul {

        @Test
        @DisplayName("un pourcentage s'applique au sous-total, arrondi vers le bas")
        void pourcentage() {
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(code(TypePromo.POURCENT, 10L)));
            StepVerifier.create(service.evaluer("restart", Map.of(BOUTIQUE_A, 1_005L), XOF, 1_005L))
                    .assertNext(e -> assertThat(e.remise()).isEqualTo(100L)) // floor(1005*10/100)
                    .verifyComplete();
        }

        @Test
        @DisplayName("un montant fixe ne depasse jamais le sous-total")
        void fixePlafonne() {
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(code(TypePromo.FIXE, 15_000L)));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .assertNext(e -> assertThat(e.remise()).isEqualTo(1_000L))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un code inconnu est refuse avec un message")
        void inconnu() {
            when(codes.findByCode("RESTART")).thenReturn(Mono.empty());
            StepVerifier.create(service.evaluer("restart", Map.of(), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code sous son minimum est refuse")
        void sousLeMinimum() {
            PromoCode c = code(TypePromo.FIXE, 500L);
            c.setMontantMin(2_000L);
            c.setDevise("XOF");
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code expire est refuse")
        void expire() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setFin(LocalDateTime.now().minusDays(1));
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code de boutique ne s'applique pas si le panier n'en contient rien")
        void boutiqueSansArticle() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            // Le panier ne contient que la boutique B.
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_B, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code de boutique ne compte QUE le sous-total de sa boutique")
        void boutiquePorteeEtroite() {
            PromoCode c = code(TypePromo.POURCENT, 50L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            // A = 400, B = 600, total 1000 : 50 % de 400 = 200, pas de 1000.
            StepVerifier.create(service.evaluer("RESTART",
                            Map.of(BOUTIQUE_A, 400L, BOUTIQUE_B, 600L), XOF, 1_000L))
                    .assertNext(e -> assertThat(e.remise()).isEqualTo(200L))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un montant fixe dans une autre devise est refuse")
        void deviseFixeDifferente() {
            PromoCode c = code(TypePromo.FIXE, 500L); // devise XOF (helper)
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            // Panier en EUR : un code de 500 XOF ne doit PAS se retrancher d'EUR.
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L),
                            Map.of(BOUTIQUE_A, "EUR"), 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code plateforme sur un panier multi-devises est refuse")
        void plateformeMultiDevises() {
            PromoCode c = code(TypePromo.POURCENT, 10L); // PLATEFORME
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART",
                            Map.of(BOUTIQUE_A, 400L, BOUTIQUE_B, 600L),
                            Map.of(BOUTIQUE_A, "XOF", BOUTIQUE_B, "EUR"), 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }
    }

    @Nested
    @DisplayName("La repartition sur les commandes")
    class Repartition {

        @Test
        @DisplayName("un code plateforme se repartit au prorata, la derniere absorbe l'arrondi")
        void plateformeProrata() {
            PromoCode c = code(TypePromo.POURCENT, 10L); // PLATEFORME
            LinkedHashMap<UUID, Long> montants = new LinkedHashMap<>();
            montants.put(BOUTIQUE_A, 333L);
            montants.put(BOUTIQUE_B, 667L);
            // 10 % de 1000 = 100. A : floor(100*333/1000)=33 ; B : 100-33 = 67.
            Map<UUID, Long> parts = service.repartir(c, 100L, montants);
            assertThat(parts.get(BOUTIQUE_A)).isEqualTo(33L);
            assertThat(parts.get(BOUTIQUE_B)).isEqualTo(67L);
            assertThat(parts.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(100L);
        }

        @Test
        @DisplayName("un code boutique met toute la remise sur sa boutique")
        void boutiqueConcentree() {
            PromoCode c = code(TypePromo.FIXE, 200L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            LinkedHashMap<UUID, Long> montants = new LinkedHashMap<>();
            montants.put(BOUTIQUE_A, 400L);
            montants.put(BOUTIQUE_B, 600L);
            Map<UUID, Long> parts = service.repartir(c, 200L, montants);
            assertThat(parts).containsOnlyKeys(BOUTIQUE_A);
            assertThat(parts.get(BOUTIQUE_A)).isEqualTo(200L);
        }

        @Test
        @DisplayName("une part ne depasse jamais le montant de sa commande")
        void jamaisAuDessusDuMontant() {
            PromoCode c = code(TypePromo.POURCENT, 100L); // 100 %
            LinkedHashMap<UUID, Long> montants = new LinkedHashMap<>();
            montants.put(BOUTIQUE_A, 10L);
            montants.put(BOUTIQUE_B, 5L);
            Map<UUID, Long> parts = service.repartir(c, 15L, montants);
            assertThat(parts.get(BOUTIQUE_A)).isLessThanOrEqualTo(10L);
            assertThat(parts.get(BOUTIQUE_B)).isLessThanOrEqualTo(5L);
        }
    }

    @Nested
    @DisplayName("Le plafond d'utilisation")
    class Plafond {

        @Test
        @DisplayName("l'usage est accorde quand l'increment atomique touche une ligne")
        void accorde() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.incrementerUsage(c.getId())).thenReturn(Mono.just(1));
            StepVerifier.create(service.honorerUnUsage(c))
                    .expectNext(c)
                    .verifyComplete();
        }

        @Test
        @DisplayName("l'usage est refuse quand l'increment ne touche rien (plafond atteint)")
        void refuse() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.incrementerUsage(c.getId())).thenReturn(Mono.just(0));
            StepVerifier.create(service.honorerUnUsage(c))
                    .expectError(OrderException.class)
                    .verify();
        }

        /**
         * La restitution rend un usage consomme : sans elle, chaque annulation
         * laissait un usage debite pour une vente qui n'avait pas eu lieu, et un
         * code a plafond finissait par se bloquer seul. Le code est normalise en
         * MAJUSCULES, comme a l'increment.
         */
        @Test
        @DisplayName("la restitution decremente l'usage, par code normalise")
        void restitution() {
            when(codes.restituerUsageParCode("RESTART")).thenReturn(Mono.just(1));

            StepVerifier.create(service.restituerUnUsage("restart"))
                    .verifyComplete();

            verify(codes).restituerUsageParCode("RESTART");
        }

        /** Restituer sans code (null ou vide) ne touche pas la base. */
        @Test
        @DisplayName("restituer sans code ne touche pas la base")
        void restitutionSansCode() {
            StepVerifier.create(service.restituerUnUsage("  "))
                    .verifyComplete();

            verify(codes, never()).restituerUsageParCode(any());
        }
    }
}
