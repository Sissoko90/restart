package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.TransitionLivraison;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.TransitionLivraisonRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'applicateur de transitions de livraison, mis à l'épreuve.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * Les trois gestes qui ne doivent jamais se séparer : vérifier la légalité,
 * écrire SOUS VERROU, inscrire au registre — plus l'autorisation PAR rôle.
 *
 * <h2>Le mock IMITE la base</h2>
 *
 * {@code changerStatut} rend 1 ou 0 selon que l'état attendu correspond, comme
 * le ferait un {@code WHERE statut = :attendu}. Un mock qui rendrait toujours 1
 * ferait passer un verrou inexistant.
 */
@DisplayName("MachineDeLivraison — le verrou, le registre, le rôle")
class MachineDeLivraisonTest {

    private LivraisonRepository livraisons;
    private LivreurRepository livreurs;
    private TransitionLivraisonRepository historique;
    private SuiviService suivi;
    private NotificationDeJalon jalons;
    private MachineDeLivraison machine;

    private Livraison livraison;

    @BeforeEach
    void preparer() {
        livraisons = mock(LivraisonRepository.class);
        livreurs = mock(LivreurRepository.class);
        historique = mock(TransitionLivraisonRepository.class);
        suivi = mock(SuiviService.class);
        jalons = mock(NotificationDeJalon.class);
        machine = new MachineDeLivraison(livraisons, livreurs, historique, suivi, jalons);

        livraison = new Livraison();
        livraison.setId(UUID.randomUUID());
        livraison.setStatut(StatutLivraison.CREEE);

        // Le registre accepte et rend ce qu'on lui donne, comme un save() réel.
        when(historique.save(any(TransitionLivraison.class)))
                .thenAnswer(appel -> Mono.just(appel.getArgument(0)));
        // La purge de position réussit sans effet observable, par défaut.
        when(suivi.purger(any(UUID.class))).thenReturn(Mono.empty());
        // L'archivage de clôture (fige le dernier point durable) précède la purge.
        when(suivi.archiverCloture(any(UUID.class))).thenReturn(Mono.empty());
        // Le jalon de notification, best-effort, ne rend rien d'observable.
        when(jalons.surTransition(any(StatutLivraison.class), any(Livraison.class)))
                .thenReturn(Mono.empty());
    }

    /** Le verrou de la base : 1 si l'état attendu correspond, 0 sinon. */
    private void laBaseEstA(StatutLivraison etatReel) {
        when(livraisons.changerStatut(any(UUID.class), any(StatutLivraison.class),
                any(StatutLivraison.class), any()))
                .thenAnswer(appel -> Mono.just(appel.getArgument(1) == etatReel ? 1 : 0));
    }

    @Nested
    @DisplayName("La légalité et le rôle")
    class LegaliteEtRole {

        @Test
        @DisplayName("une transition illégale est refusée SANS toucher la base")
        void transitionIllegaleNEcritRien() {
            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.LIVREE,
                            "agent", RoleDeTransition.ADMIN, null))
                    .expectError(DeliveryException.class)
                    .verify();

            verify(livraisons, never()).changerStatut(any(), any(), any(), any());
            verify(historique, never()).save(any());
        }

        /**
         * CREEE→DEVIS est légale, mais réservée à SYSTEME/ADMIN. Un LIVREUR qui la
         * demande doit être refusé — l'autorisation vit dans la machine, pas
         * seulement au contrôleur.
         */
        @Test
        @DisplayName("un rôle non autorisé pour la transition est refusé sans écrire")
        void roleNonAutoriseRefuse() {
            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.DEVIS,
                            "un-livreur", RoleDeTransition.LIVREUR, null))
                    .expectError(DeliveryException.class)
                    .verify();

            verify(livraisons, never()).changerStatut(any(), any(), any(), any());
            verify(historique, never()).save(any());
        }

        @Test
        @DisplayName("une transition déjà faite (même état) est absorbée, idempotente")
        void memeEtatAbsorbe() {
            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.CREEE,
                            "systeme", RoleDeTransition.SYSTEME, null))
                    .assertNext(rendue -> assertThat(rendue.getStatut())
                            .isEqualTo(StatutLivraison.CREEE))
                    .verifyComplete();

            // Rien n'est écrit : un rejeu ne doit pas inscrire une transition nulle.
            verify(livraisons, never()).changerStatut(any(), any(), any(), any());
            verify(historique, never()).save(any());
        }

        @Test
        @DisplayName("une transition légale et autorisée est écrite et inscrite")
        void transitionLegalePasse() {
            laBaseEstA(StatutLivraison.CREEE);
            Livraison apres = new Livraison();
            apres.setId(livraison.getId());
            apres.setStatut(StatutLivraison.DEVIS);
            when(livraisons.findById(eq(livraison.getId()))).thenReturn(Mono.just(apres));

            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.DEVIS,
                            "systeme", RoleDeTransition.SYSTEME, "devis calculé"))
                    .assertNext(rendue -> assertThat(rendue.getStatut())
                            .isEqualTo(StatutLivraison.DEVIS))
                    .verifyComplete();

            verify(historique).save(any(TransitionLivraison.class));
        }
    }

    @Nested
    @DisplayName("Le verrou optimiste")
    class Verrou {

        /**
         * La livraison a été lue en CREEE, mais la base est déjà en DEVIS : un
         * autre appel a gagné. Le {@code WHERE statut = :attendu} ne trouve plus
         * rien (0 ligne), la transition DOIT échouer — sinon deux appels
         * écriraient tous deux (p.ex. deux clôtures = deux règlements).
         */
        @Test
        @DisplayName("une transition perdue au profit d'un autre appel échoue")
        void transitionPerdueEchoue() {
            laBaseEstA(StatutLivraison.DEVIS); // l'objet lu dit CREEE

            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.DEVIS,
                            "systeme", RoleDeTransition.SYSTEME, null))
                    .expectError(DeliveryException.class)
                    .verify();
        }

        @Test
        @DisplayName("une transition perdue n'inscrit RIEN au registre")
        void transitionPerdueNInscritRien() {
            laBaseEstA(StatutLivraison.DEVIS);

            machine.faireAvancer(livraison, StatutLivraison.DEVIS, "systeme",
                            RoleDeTransition.SYSTEME, null)
                    .onErrorResume(e -> Mono.empty())
                    .block();

            verify(historique, never()).save(any());
        }
    }

    @Nested
    @DisplayName("Le registre")
    class Registre {

        @Test
        @DisplayName("la transition inscrit les deux états, l'auteur et son rôle, sans identifiant")
        void inscriptionComplete() {
            laBaseEstA(StatutLivraison.CREEE);
            when(livraisons.findById(any(UUID.class))).thenReturn(Mono.just(livraison));

            machine.faireAvancer(livraison, StatutLivraison.DEVIS, "agent-7",
                    RoleDeTransition.ADMIN, "motif").block();

            ArgumentCaptor<TransitionLivraison> capture =
                    ArgumentCaptor.forClass(TransitionLivraison.class);
            verify(historique).save(capture.capture());
            TransitionLivraison inscrit = capture.getValue();

            assertThat(inscrit.getDeStatut()).isEqualTo(StatutLivraison.CREEE);
            assertThat(inscrit.getVersStatut()).isEqualTo(StatutLivraison.DEVIS);
            assertThat(inscrit.getParQui()).isEqualTo("agent-7");
            assertThat(inscrit.getRole()).isEqualTo(RoleDeTransition.ADMIN);
            assertThat(inscrit.getDeliveryId()).isEqualTo(livraison.getId());
            assertThat(inscrit.getId())
                    .withFailMessage("""
                            Un identifiant est assigné avant l'écriture.

                            R2DBC émettrait un UPDATE pour une ligne jamais insérée, et \
                            le save() serait silencieusement sans effet : une transition \
                            perdue, donc un trou dans l'historique d'arbitrage.""")
                    .isNull();
        }

        @Test
        @DisplayName("la création s'inscrit avec un état de départ NUL")
        void creationSansEtatPrecedent() {
            UUID id = UUID.randomUUID();

            machine.inscrireLaCreation(id, "systeme").block();

            ArgumentCaptor<TransitionLivraison> capture =
                    ArgumentCaptor.forClass(TransitionLivraison.class);
            verify(historique).save(capture.capture());
            TransitionLivraison inscrit = capture.getValue();

            assertThat(inscrit.getDeStatut()).isNull();
            assertThat(inscrit.getVersStatut()).isEqualTo(StatutLivraison.CREEE);
            assertThat(inscrit.getRole()).isEqualTo(RoleDeTransition.SYSTEME);
        }
    }

    @Nested
    @DisplayName("La position temps réel suit la course")
    class Suivi {

        /**
         * {@code EN_LIVRAISON→LIVREE} fait sortir la mission du suivi : la position
         * courante n'a plus d'objet et doit être purgée de Redis dans la foulée.
         */
        @Test
        @DisplayName("quitter le suivi (LIVREE) purge la position")
        void sortieDuSuiviPurge() {
            livraison.setStatut(StatutLivraison.EN_LIVRAISON);
            laBaseEstA(StatutLivraison.EN_LIVRAISON);
            Livraison apres = new Livraison();
            apres.setId(livraison.getId());
            apres.setStatut(StatutLivraison.LIVREE);
            when(livraisons.findById(eq(livraison.getId()))).thenReturn(Mono.just(apres));

            machine.faireAvancer(livraison, StatutLivraison.LIVREE, "un-livreur",
                    RoleDeTransition.LIVREUR, null).block();

            verify(suivi).purger(livraison.getId());
        }

        /**
         * {@code AFFECTEE→COLLECTEE} reste DANS le suivi (le livreur est toujours en
         * route) : surtout ne pas purger une position encore utile.
         */
        @Test
        @DisplayName("rester dans le suivi (COLLECTEE) ne purge rien")
        void maintienDansLeSuiviNePurgePas() {
            livraison.setStatut(StatutLivraison.AFFECTEE);
            laBaseEstA(StatutLivraison.AFFECTEE);
            Livraison apres = new Livraison();
            apres.setId(livraison.getId());
            apres.setStatut(StatutLivraison.COLLECTEE);
            when(livraisons.findById(eq(livraison.getId()))).thenReturn(Mono.just(apres));

            machine.faireAvancer(livraison, StatutLivraison.COLLECTEE, "un-livreur",
                    RoleDeTransition.LIVREUR, null).block();

            verify(suivi, never()).purger(any(UUID.class));
        }
    }

    @Nested
    @DisplayName("Les jalons notifient l'acheteur")
    class Jalons {

        /**
         * Un jalon (ici COLLECTEE) annonce la progression à l'acheteur, avec la
         * mission RECHARGÉE (son nouvel état) — pas celle lue en entrée.
         */
        @Test
        @DisplayName("une transition de jalon publie une notification")
        void transitionDeJalonNotifie() {
            livraison.setStatut(StatutLivraison.AFFECTEE);
            laBaseEstA(StatutLivraison.AFFECTEE);
            Livraison apres = new Livraison();
            apres.setId(livraison.getId());
            apres.setStatut(StatutLivraison.COLLECTEE);
            when(livraisons.findById(eq(livraison.getId()))).thenReturn(Mono.just(apres));

            machine.faireAvancer(livraison, StatutLivraison.COLLECTEE, "un-livreur",
                    RoleDeTransition.LIVREUR, null).block();

            verify(jalons).surTransition(StatutLivraison.COLLECTEE, apres);
        }

        /**
         * Même un jalon qui échoue à l'émission ne fait pas échouer la transition :
         * elle est l'écriture qui compte, la notification est best-effort.
         */
        @Test
        @DisplayName("un jalon en échec ne fait pas échouer la transition")
        void jalonEnEchecNeCassePasLaTransition() {
            livraison.setStatut(StatutLivraison.AFFECTEE);
            laBaseEstA(StatutLivraison.AFFECTEE);
            Livraison apres = new Livraison();
            apres.setId(livraison.getId());
            apres.setStatut(StatutLivraison.COLLECTEE);
            when(livraisons.findById(eq(livraison.getId()))).thenReturn(Mono.just(apres));
            when(jalons.surTransition(any(StatutLivraison.class), any(Livraison.class)))
                    .thenReturn(Mono.error(new RuntimeException("bus indisponible")));

            // La transition aboutit malgré l'échec du jalon.
            StepVerifier.create(machine.faireAvancer(livraison, StatutLivraison.COLLECTEE,
                            "un-livreur", RoleDeTransition.LIVREUR, null))
                    .assertNext(rendue -> assertThat(rendue.getStatut())
                            .isEqualTo(StatutLivraison.COLLECTEE))
                    .verifyComplete();
        }
    }
}
