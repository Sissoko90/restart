package com.restart.delivery_service.service;

import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.delivery_service.client.ClientNotification;
import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.InvitationRequests.InviterLivreur;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.entities.InvitationLivreur;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.Vehicule;
import com.restart.delivery_service.enums.StatutInvitation;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.enums.TypePrestation;
import com.restart.delivery_service.repository.InvitationLivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le flux d'invitation sur ses invariants de sécurité : le partenaire ne porte
 * jamais de compte dans l'invitation, l'acceptation lie le compte de l'APPELANT
 * (son {@code sub}), l'usage est unique, et un jeton inconnu/échu reste opaque.
 */
@DisplayName("InvitationLivreurService — consentement et usage unique")
class InvitationLivreurServiceTest {

    private PartenaireRepository partenaires;
    private InvitationLivreurRepository invitations;
    private VehiculeRepository vehicules;
    private FleetService flotte;
    private ClientNotification notifications;
    private com.restart.delivery_service.client.ClientMedia media;
    private InvitationLivreurService service;

    private final UUID partId = UUID.randomUUID();

    @BeforeEach
    void init() {
        partenaires = mock(PartenaireRepository.class);
        invitations = mock(InvitationLivreurRepository.class);
        vehicules = mock(VehiculeRepository.class);
        flotte = mock(FleetService.class);
        notifications = mock(ClientNotification.class);
        when(notifications.publier(any())).thenReturn(Mono.empty());
        media = mock(com.restart.delivery_service.client.ClientMedia.class);
        when(media.exigerProprietaire(any(), any())).thenReturn(Mono.empty());
        service = new InvitationLivreurService(
                partenaires, invitations, vehicules, flotte, notifications, media, 7L);
    }

    private Partenaire partenaire(StatutPartenaire statut, boolean actif) {
        Partenaire p = new Partenaire();
        p.setId(partId);
        p.setAuthUserId("u-part");
        p.setNom("Boutique Awa");
        p.setStatut(statut);
        p.setActif(actif);
        return p;
    }

    private InvitationLivreur ouverte() {
        InvitationLivreur inv = new InvitationLivreur();
        inv.setId(UUID.randomUUID());
        inv.setPartenaireId(partId);
        inv.setNom("Awa");
        inv.setStatut(StatutInvitation.EN_ATTENTE);
        inv.setExpireLe(LocalDateTime.now().plusDays(3));
        return inv;
    }

    private LivreurDetail detailBidon() {
        return new LivreurDetail(UUID.randomUUID(), "u-invite", "Awa", null, null,
                null, null, null, null, null, null, true, false,
                TypePrestation.PARTNER_MANAGED.name(), partId, null, null, null, 0, null,
                "EN_ATTENTE", null, null, null);
    }

    @Test
    @DisplayName("inviter impose le partenaire, ne porte aucun compte, et ne rend le jeton qu'en clair une fois")
    void inviterForceLePerimetreEtNePorteAucunCompte() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        when(invitations.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

        InviterLivreur req = new InviterLivreur("Awa", "+223700", "awa@ex.ml", null, 2, null, null, null, null);

        AtomicReference<String> jeton = new AtomicReference<>();
        StepVerifier.create(service.inviter("u-part", req))
                .assertNext(creee -> {
                    assertThat(creee.token()).isNotBlank();
                    assertThat(creee.invitation().statut()).isEqualTo("EN_ATTENTE");
                    jeton.set(creee.token());
                })
                .verifyComplete();

        ArgumentCaptor<InvitationLivreur> capteur = ArgumentCaptor.forClass(InvitationLivreur.class);
        verify(invitations).save(capteur.capture());
        InvitationLivreur enregistre = capteur.getValue();
        assertThat(enregistre.getPartenaireId()).isEqualTo(partId);
        assertThat(enregistre.getStatut()).isEqualTo(StatutInvitation.EN_ATTENTE);
        assertThat(enregistre.getExpireLe()).isAfter(LocalDateTime.now());
        // On ne stocke que l'empreinte, jamais le jeton en clair.
        assertThat(enregistre.getTokenHash()).isNotBlank().isNotEqualTo(jeton.get());

        // Le code part vers l'invité par courriel, en clair dans les variables
        // (pas en lien), vers sa coordonnée directe (il n'a pas de compte).
        ArgumentCaptor<DemandeDeNotification> notif = ArgumentCaptor.forClass(DemandeDeNotification.class);
        verify(notifications).publier(notif.capture());
        DemandeDeNotification envoyee = notif.getValue();
        assertThat(envoyee.destinataireId()).isNull();
        assertThat(envoyee.destinataireDeSecours()).isEqualTo("awa@ex.ml");
        assertThat(envoyee.modele()).isEqualTo("delivery.invitation-livreur");
        assertThat(envoyee.variables()).containsEntry("code", jeton.get());
        assertThat(envoyee.canaux()).containsExactly(CanalDeNotification.COURRIEL);
    }

    @Test
    @DisplayName("inviter sans courriel enregistre l'invitation mais n'envoie aucune notification")
    void inviterSansCourrielNenvoieRien() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        when(invitations.save(any())).thenAnswer(a -> Mono.just(a.getArgument(0)));

        InviterLivreur req = new InviterLivreur("Awa", "+223700", null, null, 2, null, null, null, null);

        StepVerifier.create(service.inviter("u-part", req))
                .expectNextCount(1)
                .verifyComplete();

        verify(invitations).save(any());
        verify(notifications, never()).publier(any());
    }

    @Test
    @DisplayName("un partenaire suspendu ne peut pas inviter (404) et rien n'est enregistré")
    void inviterRefuseSiPartenaireSuspendu() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, false)));

        InviterLivreur req = new InviterLivreur("Awa", null, null, null, null, null, null, null, null);

        StepVerifier.create(service.inviter("u-part", req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(invitations, never()).save(any());
    }

    @Test
    @DisplayName("inviter en pré-rattachant le véhicule d'un autre partenaire est refusé (404)")
    void inviterVehiculeDunAutrePartenaireRefuse() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID vehAutre = UUID.randomUUID();
        Vehicule v = new Vehicule();
        v.setId(vehAutre);
        v.setPartenaireId(UUID.randomUUID()); // un AUTRE partenaire
        when(vehicules.findById(vehAutre)).thenReturn(Mono.just(v));

        InviterLivreur req = new InviterLivreur("Awa", null, null, null, null, vehAutre, null, null, null);

        StepVerifier.create(service.inviter("u-part", req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(invitations, never()).save(any());
    }

    @Test
    @DisplayName("accepter lie le compte de l'APPELANT (son sub), jamais une valeur du corps")
    void accepterLieLeCompteDeLappelant() {
        InvitationLivreur inv = ouverte();
        when(invitations.findByTokenHash(any())).thenReturn(Mono.just(inv));
        when(invitations.reclamer(any(), any())).thenReturn(Mono.just(1));
        when(flotte.creerLivreur(any(), any())).thenReturn(Mono.just(detailBidon()));

        StepVerifier.create(service.accepter("u-invite", "le-jeton"))
                .expectNextCount(1)
                .verifyComplete();

        ArgumentCaptor<LivreurCreate> capteur = ArgumentCaptor.forClass(LivreurCreate.class);
        verify(flotte).creerLivreur(capteur.capture(), any());
        LivreurCreate envoye = capteur.getValue();
        assertThat(envoye.authUserId()).isEqualTo("u-invite");
        assertThat(envoye.typePrestation()).isEqualTo(TypePrestation.PARTNER_MANAGED);
        assertThat(envoye.partenaireId()).isEqualTo(partId);
    }

    @Test
    @DisplayName("accepter une invitation déjà réclamée (0 ligne) est un conflit (409) et ne crée aucun livreur")
    void accepterDejaReclameeConflit() {
        InvitationLivreur inv = ouverte();
        when(invitations.findByTokenHash(any())).thenReturn(Mono.just(inv));
        when(invitations.reclamer(any(), any())).thenReturn(Mono.just(0));

        StepVerifier.create(service.accepter("u-invite", "le-jeton"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        verify(flotte, never()).creerLivreur(any(), any());
    }

    @Test
    @DisplayName("prévisualiser une invitation d'un partenaire suspendu reste opaque (404)")
    void apercuPartenaireSuspenduRefuse() {
        InvitationLivreur inv = ouverte();
        when(invitations.findByTokenHash(any())).thenReturn(Mono.just(inv));
        // Le partenaire émetteur a été suspendu depuis l'émission (actif = false).
        when(partenaires.findById(partId))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, false)));

        StepVerifier.create(service.apercu("le-jeton"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("accepter un jeton inconnu reste opaque (404)")
    void accepterJetonInconnu() {
        when(invitations.findByTokenHash(any())).thenReturn(Mono.empty());

        StepVerifier.create(service.accepter("u-invite", "jeton-bidon"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).creerLivreur(any(), any());
    }

    @Test
    @DisplayName("révoquer une invitation qui n'est pas la sienne ne touche rien (404)")
    void revoquerPasLaMienne() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        when(invitations.revoquerDuPartenaire(any(), any())).thenReturn(Mono.just(0));

        StepVerifier.create(service.revoquer("u-part", UUID.randomUUID()))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }
}
