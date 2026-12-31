package com.restart.order_service.service;

import com.restart.order_service.dto.request.CreationPromoRequest;
import com.restart.order_service.dto.request.DemandeBoutiquePromoRequest;
import com.restart.order_service.dto.request.MajPromoRequest;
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
import org.springframework.dao.DataIntegrityViolationException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Couverture des surfaces d'ADMINISTRATION et de BOUTIQUE de {@link ServiceDePromo}
 * (creation, modification, (de)activation, suppression, demande, approbation,
 * refus, annulation, affichage), ainsi que des branches d'evaluation non
 * exercees par {@code ServiceDePromoTest}.
 *
 * <p>Fichier NEUF : le test existant reste intact. Ici on se concentre sur le
 * cycle de vie et le mapping, la ou l'autre fixe surtout le calcul d'argent.
 */
@DisplayName("ServiceDePromo (couverture CRUD + cycle de vie)")
class ServiceDePromoCouvertureTest {

    private PromoCodeRepository codes;
    private ServiceDePromo service;

    private static final UUID BOUTIQUE_A = UUID.randomUUID();
    private static final UUID BOUTIQUE_B = UUID.randomUUID();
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
        c.setDevise("XOF");
        return c;
    }

    /* =====================================================================
       Evaluation : branches restantes
       ===================================================================== */

    @Nested
    @DisplayName("Evaluation : branches de validite")
    class Evaluation {

        @Test
        @DisplayName("un code vide (blanc) est refuse avant meme de chercher en base")
        void codeBlanc() {
            StepVerifier.create(service.evaluer("   ", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
            verify(codes, never()).findByCode(any());
        }

        @Test
        @DisplayName("un code null est refuse")
        void codeNull() {
            StepVerifier.create(service.evaluer(null, Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code non approuve (en demande) est refuse")
        void nonApprouve() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setStatut(StatutPromo.DEMANDE);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code desactive est refuse")
        void desactive() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setActif(false);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code pas encore actif (debut futur) est refuse")
        void pasEncoreActif() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setDebut(LocalDateTime.now().plusDays(1));
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code ayant atteint son plafond d'usage est refuse")
        void plafondAtteint() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setUsageMax(5L);
            c.setUsageCount(5L);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("un code dans sa fenetre, actif et sous plafond est accepte (debut passe, fin future)")
        void acceptePleinementValide() {
            PromoCode c = code(TypePromo.POURCENT, 20L);
            c.setDebut(LocalDateTime.now().minusDays(1));
            c.setFin(LocalDateTime.now().plusDays(1));
            c.setUsageMax(100L);
            c.setUsageCount(1L);
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            StepVerifier.create(service.evaluer("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .assertNext(e -> assertThat(e.remise()).isEqualTo(200L))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un code plateforme ignore les boutiques a sous-total nul pour la devise commune")
        void deviseCommuneIgnoreLesVides() {
            PromoCode c = code(TypePromo.POURCENT, 10L); // PLATEFORME
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(c));
            // B a un sous-total nul : sa devise ne doit pas entrer dans le calcul
            // de la devise commune. Seule A (XOF) compte -> commune = XOF, accepte.
            LinkedHashMap<UUID, Long> parBoutique = new LinkedHashMap<>();
            parBoutique.put(BOUTIQUE_A, 1_000L);
            parBoutique.put(BOUTIQUE_B, 0L);
            StepVerifier.create(service.evaluer("RESTART", parBoutique,
                            Map.of(BOUTIQUE_A, "XOF", BOUTIQUE_B, "EUR"), 1_000L))
                    .assertNext(e -> assertThat(e.remise()).isEqualTo(100L))
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Remise best-effort (affichage)")
    class BestEffort {

        @Test
        @DisplayName("code null : remise 0, sans toucher la base")
        void codeNull() {
            StepVerifier.create(service.remiseBestEffort(null, Map.of(), XOF, 0L))
                    .expectNext(0L)
                    .verifyComplete();
            verify(codes, never()).findByCode(any());
        }

        @Test
        @DisplayName("code valide : rend la remise calculee")
        void valide() {
            when(codes.findByCode("RESTART")).thenReturn(Mono.just(code(TypePromo.POURCENT, 10L)));
            StepVerifier.create(service.remiseBestEffort("restart", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectNext(100L)
                    .verifyComplete();
        }

        @Test
        @DisplayName("code en erreur (inconnu) : remise 0, jamais d'erreur a l'affichage")
        void erreurRamenee0() {
            when(codes.findByCode("RESTART")).thenReturn(Mono.empty());
            StepVerifier.create(service.remiseBestEffort("RESTART", Map.of(BOUTIQUE_A, 1_000L), XOF, 1_000L))
                    .expectNext(0L)
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Repartition : branches de garde")
    class Repartition {

        @Test
        @DisplayName("une remise totale nulle ne repartit rien")
        void remiseNulle() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            LinkedHashMap<UUID, Long> montants = new LinkedHashMap<>();
            montants.put(BOUTIQUE_A, 1_000L);
            assertThat(service.repartir(c, 0L, montants)).isEmpty();
        }

        @Test
        @DisplayName("une base nulle (que des montants a zero) ne repartit rien")
        void baseNulle() {
            PromoCode c = code(TypePromo.POURCENT, 10L); // PLATEFORME
            LinkedHashMap<UUID, Long> montants = new LinkedHashMap<>();
            montants.put(BOUTIQUE_A, 0L);
            montants.put(BOUTIQUE_B, 0L);
            assertThat(service.repartir(c, 100L, montants)).isEmpty();
        }
    }

    /* =====================================================================
       Accueil + lecture admin
       ===================================================================== */

    @Test
    @DisplayName("l'accueil mappe les codes publics (sans donnees internes)")
    void publiquesAccueil() {
        PromoCode c = code(TypePromo.FIXE, 500L);
        c.setLibelle("Rentree");
        when(codes.affichablesALAccueil(any())).thenReturn(Flux.just(c));
        StepVerifier.create(service.publiquesAccueil())
                .assertNext(r -> {
                    assertThat(r.code()).isEqualTo("RESTART");
                    assertThat(r.libelle()).isEqualTo("Rentree");
                    assertThat(r.devise()).isEqualTo("XOF");
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("la console admin liste tous les codes, recents d'abord")
    void toutesPourAdmin() {
        when(codes.tousRecentsDAbord()).thenReturn(Flux.just(code(TypePromo.POURCENT, 10L)));
        StepVerifier.create(service.toutesPourAdmin())
                .assertNext(r -> assertThat(r.portee()).isEqualTo(PorteePromo.PLATEFORME))
                .verifyComplete();
    }

    /* =====================================================================
       Creation / modification par admin
       ===================================================================== */

    @Nested
    @DisplayName("Creation par admin")
    class Creation {

        private CreationPromoRequest requete(String type, Long valeur, String devise, Boolean actif) {
            return new CreationPromoRequest("NOEL25", type, valeur, 1_000L,
                    null, null, actif, 50L, true, "Noel", "Promo de Noel", devise);
        }

        @Test
        @DisplayName("un pourcentage valide est cree, approuve d'emblee, devise ignoree")
        void pourcentOk() {
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.creerParAdmin(requete("POURCENT", 25L, "XOF", null)))
                    .assertNext(r -> {
                        assertThat(r.code()).isEqualTo("NOEL25");
                        assertThat(r.statut()).isEqualTo(StatutPromo.APPROUVE);
                        assertThat(r.portee()).isEqualTo(PorteePromo.PLATEFORME);
                        assertThat(r.actif()).isTrue();          // defaut quand null
                        assertThat(r.devise()).isNull();         // POURCENT -> devise nulle
                        assertThat(r.usageCount()).isZero();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("un montant fixe valide conserve sa devise, actif explicitement a false")
        void fixeOk() {
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.creerParAdmin(requete("FIXE", 2_000L, "XOF", false)))
                    .assertNext(r -> {
                        assertThat(r.type()).isEqualTo(TypePromo.FIXE);
                        assertThat(r.devise()).isEqualTo("XOF");
                        assertThat(r.actif()).isFalse();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("un code en doublon rend une erreur expliquee")
        void doublon() {
            when(codes.save(any())).thenReturn(Mono.error(new DataIntegrityViolationException("dup")));
            StepVerifier.create(service.creerParAdmin(requete("POURCENT", 25L, null, true)))
                    .expectError(OrderException.class)
                    .verify();
        }

        // Les garde-fous de coherence (type, bornes, devise, fenetre) sont verifies
        // de maniere SYNCHRONE, avant la construction du Mono : l'exception jaillit
        // a l'appel, pas dans le flux reactif.

        @Test
        @DisplayName("un type inconnu est refuse")
        void typeInconnu() {
            assertThatThrownBy(() -> service.creerParAdmin(requete("CADEAU", 25L, null, true)))
                    .isInstanceOf(OrderException.class);
            verify(codes, never()).save(any());
        }

        @Test
        @DisplayName("un pourcentage hors bornes (>100) est refuse")
        void pourcentHorsBornes() {
            assertThatThrownBy(() -> service.creerParAdmin(requete("POURCENT", 150L, null, true)))
                    .isInstanceOf(OrderException.class);
        }

        @Test
        @DisplayName("un montant fixe sans devise est refuse")
        void fixeSansDevise() {
            assertThatThrownBy(() -> service.creerParAdmin(requete("FIXE", 2_000L, "  ", true)))
                    .isInstanceOf(OrderException.class);
        }

        @Test
        @DisplayName("une fenetre incoherente (fin avant debut) est refusee")
        void fenetreIncoherente() {
            LocalDateTime debut = LocalDateTime.now();
            CreationPromoRequest d = new CreationPromoRequest("NOEL25", "POURCENT", 25L, 0L,
                    debut, debut.minusDays(1), true, null, true, null, null, null);
            assertThatThrownBy(() -> service.creerParAdmin(d))
                    .isInstanceOf(OrderException.class);
        }
    }

    @Nested
    @DisplayName("Modification / activation / suppression par admin")
    class Modification {

        private MajPromoRequest maj(Long valeur) {
            return new MajPromoRequest(valeur, 500L, null, null, true, 10L, false,
                    "Libelle", "Desc", null);
        }

        @Test
        @DisplayName("modifier un code existant applique les champs et sauvegarde")
        void modifierOk() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.modifierParAdmin(c.getId(), maj(30L)))
                    .assertNext(r -> {
                        assertThat(r.valeur()).isEqualTo(30L);
                        assertThat(r.montantMin()).isEqualTo(500L);
                        assertThat(r.libelle()).isEqualTo("Libelle");
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("modifier un code absent rend introuvable")
        void modifierAbsent() {
            UUID id = UUID.randomUUID();
            when(codes.findById(id)).thenReturn(Mono.empty());
            StepVerifier.create(service.modifierParAdmin(id, maj(30L)))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("modifier avec un pourcentage invalide est refuse (coherence sur le type existant)")
        void modifierIncoherent() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            StepVerifier.create(service.modifierParAdmin(c.getId(), maj(0L)))
                    .expectError(OrderException.class)
                    .verify();
            verify(codes, never()).save(any());
        }

        @Test
        @DisplayName("definir actif bascule le drapeau et sauvegarde")
        void definirActif() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.definirActif(c.getId(), false))
                    .assertNext(r -> assertThat(r.actif()).isFalse())
                    .verifyComplete();
        }

        @Test
        @DisplayName("definir actif sur un code absent rend introuvable")
        void definirActifAbsent() {
            UUID id = UUID.randomUUID();
            when(codes.findById(id)).thenReturn(Mono.empty());
            StepVerifier.create(service.definirActif(id, true))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("supprimer un code existant le retire")
        void supprimerOk() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.delete(c)).thenReturn(Mono.empty());
            StepVerifier.create(service.supprimerParAdmin(c.getId()))
                    .verifyComplete();
            verify(codes).delete(c);
        }

        @Test
        @DisplayName("supprimer un code absent rend introuvable")
        void supprimerAbsent() {
            UUID id = UUID.randomUUID();
            when(codes.findById(id)).thenReturn(Mono.empty());
            StepVerifier.create(service.supprimerParAdmin(id))
                    .expectError(OrderException.class)
                    .verify();
        }
    }

    /* =====================================================================
       Boutique : demande -> approbation
       ===================================================================== */

    @Nested
    @DisplayName("Cycle boutique")
    class Boutique {

        private DemandeBoutiquePromoRequest demande() {
            return new DemandeBoutiquePromoRequest("SHOP10", "POURCENT", 10L, 0L,
                    null, null, 20L, "Ma promo", "Desc", null);
        }

        @Test
        @DisplayName("proposer nait au statut DEMANDE, portee BOUTIQUE, boutique et demandeur du jeton")
        void proposerOk() {
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.proposerParBoutique(demande(), BOUTIQUE_A, "user-42"))
                    .assertNext(r -> {
                        assertThat(r.statut()).isEqualTo(StatutPromo.DEMANDE);
                        assertThat(r.portee()).isEqualTo(PorteePromo.BOUTIQUE);
                        assertThat(r.boutiqueId()).isEqualTo(BOUTIQUE_A);
                        assertThat(r.demandePar()).isEqualTo("user-42");
                        assertThat(r.visibleAccueil()).isTrue();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("proposer un code en doublon rend une erreur expliquee")
        void proposerDoublon() {
            when(codes.save(any())).thenReturn(Mono.error(new DataIntegrityViolationException("dup")));
            StepVerifier.create(service.proposerParBoutique(demande(), BOUTIQUE_A, "user-42"))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("mes demandes liste les codes de la boutique")
        void mesDemandes() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            when(codes.boutiqueCodesRecents(BOUTIQUE_A)).thenReturn(Flux.just(c));
            StepVerifier.create(service.mesDemandes(BOUTIQUE_A))
                    .assertNext(r -> assertThat(r.boutiqueId()).isEqualTo(BOUTIQUE_A))
                    .verifyComplete();
        }

        @Test
        @DisplayName("annuler sa propre demande en attente la supprime")
        void annulerOk() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            c.setStatut(StatutPromo.DEMANDE);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.delete(c)).thenReturn(Mono.empty());
            StepVerifier.create(service.annulerDemande(c.getId(), BOUTIQUE_A))
                    .verifyComplete();
            verify(codes).delete(c);
        }

        @Test
        @DisplayName("annuler la demande d'une AUTRE boutique rend introuvable (404, pas 403)")
        void annulerAutreBoutique() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            c.setStatut(StatutPromo.DEMANDE);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            StepVerifier.create(service.annulerDemande(c.getId(), BOUTIQUE_B))
                    .expectError(OrderException.class)
                    .verify();
            verify(codes, never()).delete(any());
        }

        @Test
        @DisplayName("annuler une demande deja tranchee (approuvee) rend introuvable")
        void annulerDejaTranchee() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            c.setStatut(StatutPromo.APPROUVE);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            StepVerifier.create(service.annulerDemande(c.getId(), BOUTIQUE_A))
                    .expectError(OrderException.class)
                    .verify();
        }

        @Test
        @DisplayName("approuver une demande en attente la publie")
        void approuverOk() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            c.setStatut(StatutPromo.DEMANDE);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.approuver(c.getId()))
                    .assertNext(r -> {
                        assertThat(r.statut()).isEqualTo(StatutPromo.APPROUVE);
                        assertThat(r.motifRefus()).isNull();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("refuser une demande en attente conserve le motif")
        void refuserOk() {
            PromoCode c = code(TypePromo.POURCENT, 10L);
            c.setPortee(PorteePromo.BOUTIQUE);
            c.setBoutiqueId(BOUTIQUE_A);
            c.setStatut(StatutPromo.DEMANDE);
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            when(codes.save(any())).thenAnswer(inv -> Mono.just(inv.getArgument(0)));
            StepVerifier.create(service.refuser(c.getId(), "Code ambigu"))
                    .assertNext(r -> {
                        assertThat(r.statut()).isEqualTo(StatutPromo.REFUSE);
                        assertThat(r.motifRefus()).isEqualTo("Code ambigu");
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("trancher un code plateforme (deja approuve) est refuse")
        void trancherPlateforme() {
            PromoCode c = code(TypePromo.POURCENT, 10L); // PLATEFORME + APPROUVE
            when(codes.findById(c.getId())).thenReturn(Mono.just(c));
            StepVerifier.create(service.approuver(c.getId()))
                    .expectError(OrderException.class)
                    .verify();
            verify(codes, never()).save(any());
        }

        @Test
        @DisplayName("trancher une demande absente rend introuvable")
        void trancherAbsent() {
            UUID id = UUID.randomUUID();
            when(codes.findById(id)).thenReturn(Mono.empty());
            StepVerifier.create(service.refuser(id, "x"))
                    .expectError(OrderException.class)
                    .verify();
        }
    }
}
