package com.restart.delivery_service.erasure;

import com.restart.delivery_service.repository.EvaluationLivreurRepository;
import com.restart.delivery_service.repository.InvitationLivreurRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PartenaireWebhookRepository;
import com.restart.delivery_service.repository.PenaliteRepository;
import com.restart.delivery_service.repository.TraceLivraisonRepository;
import com.restart.delivery_service.repository.WebhookEnvoiRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'effacement RGPD côté delivery : on ANONYMISE, on ne supprime pas, et on
 * rapporte un COMPTE — y compris zéro.
 *
 * <h2>Pourquoi tester le compte</h2>
 *
 * Le compte alimente le registre de preuve (art. 5.2 : démontrer la conformité).
 * Un service qui ne détient rien doit accuser avec 0, pas rester muet : la
 * somme des deux anonymisations doit donc TOUJOURS émettre, même nulle.
 */
@DisplayName("DeliveryErasureService — anonymise et compte (acheteur + livreur + partenaire)")
class DeliveryErasureServiceTest {

    private static final String SUJET = "sub-a-effacer";

    private LivraisonRepository livraisons;
    private LivreurRepository livreurs;
    private PartenaireRepository partenaires;
    private InvitationLivreurRepository invitations;
    private TraceLivraisonRepository traces;
    private PartenaireWebhookRepository webhooks;
    private WebhookEnvoiRepository webhookEnvois;
    private EvaluationLivreurRepository evaluations;
    private PenaliteRepository penalites;
    private DeliveryErasureService service;

    @BeforeEach
    void preparer() {
        livraisons = mock(LivraisonRepository.class);
        livreurs = mock(LivreurRepository.class);
        partenaires = mock(PartenaireRepository.class);
        invitations = mock(InvitationLivreurRepository.class);
        evaluations = mock(EvaluationLivreurRepository.class);
        traces = mock(TraceLivraisonRepository.class);
        webhooks = mock(PartenaireWebhookRepository.class);
        webhookEnvois = mock(WebhookEnvoiRepository.class);
        penalites = mock(PenaliteRepository.class);
        service = new DeliveryErasureService(livraisons, livreurs, partenaires, invitations,
                evaluations, traces, webhooks, webhookEnvois, penalites);
    }

    @Test
    @DisplayName("additionne missions, livreur, partenaire, invitations, points de piste ET nettoyage webhooks, et appelle tout")
    void additionneTout() {
        when(livraisons.anonymiserDestinationPour(eq(SUJET))).thenReturn(Mono.just(3));
        when(livreurs.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(1));
        when(partenaires.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(1));
        when(invitations.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(2));
        when(traces.marquerEffaceePour(eq(SUJET))).thenReturn(Mono.just(2));
        when(traces.supprimerPour(eq(SUJET))).thenReturn(Mono.just(5));
        when(webhooks.desactiverPourSujet(eq(SUJET))).thenReturn(Mono.just(1));
        when(webhookEnvois.annulerEnAttentePourSujet(eq(SUJET))).thenReturn(Mono.just(2));
        when(evaluations.anonymiserCommentairesPour(eq(SUJET))).thenReturn(Mono.just(4));
        when(penalites.anonymiserNotesPour(eq(SUJET))).thenReturn(Mono.just(1));

        StepVerifier.create(service.erase(SUJET))
                .expectNext(20)
                .verifyComplete();

        verify(livraisons).anonymiserDestinationPour(SUJET);
        verify(livreurs).anonymiserPour(SUJET);
        verify(partenaires).anonymiserPour(SUJET);
        verify(invitations).anonymiserPour(SUJET);
        // Le commentaire d'évaluation (PII rédigée par l'acheteur) est anonymisé.
        verify(evaluations).anonymiserCommentairesPour(SUJET);
        // Un partenaire effacé ne doit plus être notifié : config coupée, envois annulés.
        verify(webhooks).desactiverPourSujet(SUJET);
        verify(webhookEnvois).annulerEnAttentePourSujet(SUJET);
        // La note libre des pénalités du partenaire (PII possible) est vidée.
        verify(penalites).anonymiserNotesPour(SUJET);
        // Le marqueur anti-recréation est posé AVANT la suppression des points :
        // sans cet ordre, un relevé en vol pourrait recréer un point effacé.
        InOrder ordre = inOrder(traces);
        ordre.verify(traces).marquerEffaceePour(SUJET);
        ordre.verify(traces).supprimerPour(SUJET);
    }

    /**
     * Une personne inconnue de delivery : 0 + 0 = 0, mais le {@code Mono} émet
     * bien (il ne reste pas vide), sinon le listener n'accuserait jamais et
     * auth-service croirait delivery en panne.
     */
    @Test
    @DisplayName("rien à effacer rend 0 (et émet, pour que l'accusé parte)")
    void rienAEffacerRendZero() {
        when(livraisons.anonymiserDestinationPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(livreurs.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(partenaires.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(invitations.anonymiserPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(traces.marquerEffaceePour(eq(SUJET))).thenReturn(Mono.just(0));
        when(traces.supprimerPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(webhooks.desactiverPourSujet(eq(SUJET))).thenReturn(Mono.just(0));
        when(webhookEnvois.annulerEnAttentePourSujet(eq(SUJET))).thenReturn(Mono.just(0));
        when(evaluations.anonymiserCommentairesPour(eq(SUJET))).thenReturn(Mono.just(0));
        when(penalites.anonymiserNotesPour(eq(SUJET))).thenReturn(Mono.just(0));

        StepVerifier.create(service.erase(SUJET))
                .expectNext(0)
                .verifyComplete();
    }

    /**
     * Garde-fou contre la dérive de schéma : la requête d'anonymisation d'un
     * livreur DOIT remettre à NULL CHAQUE colonne de PII.
     *
     * <p>Le défaut corrigé : V12/V13 ont ajouté prénom, e-mail, pièce d'identité
     * (numéro + référence média), photo, permis (numéro + référence), mais
     * {@code anonymiserPour} n'effaçait que nom et téléphone. L'identité restait
     * reconstituable après un effacement — violation de l'article 17. Ajouter
     * une colonne de PII à {@code livreur} sans l'inscrire dans l'UPDATE fait
     * désormais ÉCHOUER ce test, au lieu de laisser une fuite silencieuse.
     */
    @Test
    @DisplayName("anonymiserPour efface TOUTES les colonnes de PII du livreur (anti-dérive)")
    void anonymiserPourEffaceToutesLesPii() throws NoSuchMethodException {
        String requete = LivreurRepository.class
                .getMethod("anonymiserPour", String.class)
                .getAnnotation(org.springframework.data.r2dbc.repository.Query.class)
                .value()
                .toLowerCase(java.util.Locale.ROOT);

        for (String colonne : new String[]{
                "nom", "prenom", "telephone", "email",
                "piece_identite", "piece_identite_ref",
                "photo_profil", "permis", "permis_ref"}) {
            org.assertj.core.api.Assertions.assertThat(requete)
                    .as("colonne de PII %s absente de l'anonymisation", colonne)
                    .contains(colonne + " = null");
        }
    }
}
