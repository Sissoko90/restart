package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.MajLivreurDuPartenaire;
import com.restart.delivery_service.dto.request.PartenaireFlotteRequests.VehiculeDuPartenaire;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * La flotte en libre-service partenaire sur ses invariants de sécurité : un
 * partenaire non approuvé/suspendu est éconduit, on ne touche que SES ressources
 * (404 sinon), et une suspension administrative n'est pas contournable depuis le
 * portail. La CRÉATION d'un livreur ne vit plus ici (voir
 * {@link InvitationLivreurServiceTest}).
 */
@DisplayName("PartenaireFlotteService — portée et suspension admin")
class PartenaireFlotteServiceTest {

    private PartenaireRepository partenaires;
    private LivreurRepository livreurs;
    private VehiculeRepository vehicules;
    private FleetService flotte;
    private com.restart.delivery_service.client.ClientMedia media;
    private PartenaireFlotteService service;

    private final UUID partId = UUID.randomUUID();

    @BeforeEach
    void init() {
        partenaires = mock(PartenaireRepository.class);
        livreurs = mock(LivreurRepository.class);
        vehicules = mock(VehiculeRepository.class);
        flotte = mock(FleetService.class);
        media = mock(com.restart.delivery_service.client.ClientMedia.class);
        when(media.exigerProprietaire(any(), any())).thenReturn(Mono.empty());
        service = new PartenaireFlotteService(partenaires, livreurs, vehicules, flotte, media);
    }

    private Partenaire partenaire(StatutPartenaire statut, boolean actif) {
        Partenaire p = new Partenaire();
        p.setId(partId);
        p.setAuthUserId("u-part");
        p.setStatut(statut);
        p.setActif(actif);
        return p;
    }

    @Test
    @DisplayName("une adhésion non approuvée ne gère pas sa flotte (404)")
    void partenaireEnAttenteRefuse() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.EN_ATTENTE, false)));

        StepVerifier.create(service.mesVehicules("u-part"))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();
    }

    @Test
    @DisplayName("modifier un livreur qui n'est pas le sien ne touche rien et répond 404")
    void modifierLivreurPasLeSien() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID autre = UUID.randomUUID();
        // La lecture d'appartenance (scopée au partenaire, pour lire le permis
        // stocké avant d'appliquer les garde-fous d'affectation) ne trouve rien :
        // ce livreur n'est pas le mien → 404 opaque, AVANT tout UPDATE. L'UPDATE
        // gardé rendrait 0 de toute façon ; ici il n'est même pas atteint.
        when(livreurs.findById(autre)).thenReturn(Mono.empty());

        MajLivreurDuPartenaire req = new MajLivreurDuPartenaire("Awa", null, null, null, null, null, null);

        StepVerifier.create(service.modifierLivreur("u-part", autre, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirLivreur(any());
    }

    @Test
    @DisplayName("réactiver un livreur suspendu par un admin échoue (0 ligne → 404)")
    void reactiverLivreurSuspenduParAdminRefuse() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID id = UUID.randomUUID();
        // La garde SQL (AND (:actif = FALSE OR suspendu_par_admin = FALSE)) rend 0 ligne.
        when(livreurs.definirActifDuPartenaire(any(), any(), anyBoolean()))
                .thenReturn(Mono.just(0));

        StepVerifier.create(service.definirActifLivreur("u-part", id, true))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        verify(flotte, never()).voirLivreur(any());
    }

    /**
     * Le portail partenaire DOIT appliquer les mêmes garde-fous d'affectation que
     * l'admin avant d'écrire : permis obligatoire pour une voiture, et un véhicule
     * tenu par un seul livreur. Ici on vérifie le CÂBLAGE — que {@code modifierLivreur}
     * invoque bien ces contrôles et propage leur refus sans écrire. La logique
     * réelle des contrôles est couverte par {@link FleetServiceTest} (ils sont
     * partagés via {@link FleetService}).
     */
    @Test
    @DisplayName("le portail partenaire applique les garde-fous d'affectation avant d'écrire (câblage)")
    void modifierLivreurAppliqueLesGardesAvantEcriture() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID monLivreur = UUID.randomUUID();
        UUID vehicule = UUID.randomUUID();

        com.restart.delivery_service.entities.Vehicule v =
                new com.restart.delivery_service.entities.Vehicule();
        v.setId(vehicule);
        v.setPartenaireId(partId);
        when(vehicules.findById(vehicule)).thenReturn(Mono.just(v));

        com.restart.delivery_service.entities.Livreur l =
                new com.restart.delivery_service.entities.Livreur();
        l.setId(monLivreur);
        l.setPartenaireId(partId);
        l.setPermis(null); // pas de permis enregistré
        when(livreurs.findById(monLivreur)).thenReturn(Mono.just(l));

        // Le garde-fou (logique réelle dans FleetService) refuse l'affectation.
        when(flotte.validerPermis(vehicule, null)).thenReturn(Mono.error(
                com.restart.delivery_service.exception.RefusExplique.conflit(
                        "Le permis est obligatoire pour un livreur affecté à une voiture")));
        // Ces deux appels sont ÉVALUÉS à l'assemblage de la chaîne (arguments de
        // .then), même s'ils ne sont jamais SOUSCRITS une fois le permis refusé :
        // un mock non stubbé rendrait null -> NPE. On rend donc des Mono réels
        // mais inertes. (En production, le même assemblage ne déclenche aucune
        // écriture : le Mono d'UPDATE n'est pas souscrit.)
        when(flotte.validerVehiculeLibre(vehicule, monLivreur)).thenReturn(Mono.empty());
        when(livreurs.majExploitationDuPartenaire(any(), any(), any(), any(), any(), any(), any(),
                any(), any()))
                .thenReturn(Mono.just(1));

        MajLivreurDuPartenaire req = new MajLivreurDuPartenaire("Awa", null, null, null, null, null, vehicule);

        StepVerifier.create(service.modifierLivreur("u-part", monLivreur, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT))
                .verify();

        // La projection de succès (dans un flatMap PARESSEUX) ne s'exécute pas :
        // preuve que le refus du garde-fou coupe la chaîne avant la lecture
        // finale. Le refus porte bien le 409 attendu ci-dessus.
        verify(flotte, never()).voirLivreur(any());
    }

    /**
     * IDOR : modifier un véhicule qui n'est pas le mien doit répondre 404 AVANT
     * tout contrôle métier. Sinon l'invariant permis↔voiture compterait les
     * conducteurs du véhicule d'autrui et un 409 servirait d'oracle cross-tenant.
     */
    @Test
    @DisplayName("modifier un véhicule qui n'est pas le sien répond 404 avant tout contrôle métier")
    void modifierVehiculePasLeSien() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID autreVehicule = UUID.randomUUID();
        // verifierVehicule : la lecture scopée au partenaire ne trouve rien → 404 opaque.
        when(vehicules.findById(autreVehicule)).thenReturn(Mono.empty());
        // On SIMULE l'oracle : l'invariant renverrait un 409 (voiture d'autrui avec un
        // conducteur sans permis). Comme verifierVehicule est en TÊTE de chaîne et échoue
        // à la souscription, ce 409 n'est jamais souscrit : la sortie reste 404.
        when(flotte.exigerPermisSiVoiture(any(), any(), any())).thenReturn(Mono.error(
                com.restart.delivery_service.exception.RefusExplique.conflit("oracle 409")));

        VehiculeDuPartenaire req = new VehiculeDuPartenaire("VOITURE", "AB-123-CD", 500, null, null, null, null);

        StepVerifier.create(service.modifierVehicule("u-part", autreVehicule, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND))
                .verify();

        // L'UPDATE (dans un Mono.defer paresseux) n'est jamais atteint : pas d'écriture,
        // et la sortie 404 (et non 409) prouve l'absence d'oracle cross-tenant.
        verify(vehicules, never()).majExploitationDuPartenaire(any(), any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    @DisplayName("le portail partenaire rejette aussi un type de véhicule hors liste fermée (400)")
    void modifierVehiculeTypeInconnu() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));

        VehiculeDuPartenaire req = new VehiculeDuPartenaire("TANK", "AB-123-CD", 500, null, null, null, null);

        StepVerifier.create(service.modifierVehicule("u-part", UUID.randomUUID(), req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        // Type refusé AVANT propriété et UPDATE : rien n'est touché.
        verify(vehicules, never()).majExploitationDuPartenaire(any(), any(), any(), any(), any(),
                any(), any(), any(), any());
    }

    @Test
    @DisplayName("ajouter un véhicule en réutilisant le même document pour deux pièces → 400")
    void ajouterVehiculeCollisionDocument() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));

        // Même documentId posé comme carte grise ET vignette : la clé de la carte
        // documentId→type entrerait en collision et n'en vérifierait qu'un seul type.
        VehiculeDuPartenaire req = new VehiculeDuPartenaire(
                "VOITURE", "AB-123-CD", 500, null, "doc-X", "doc-X", null);

        StepVerifier.create(service.ajouterVehicule("u-part", req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        // Refus AVANT tout appel media et toute écriture.
        verify(media, never()).exigerProprietaire(any(), any());
        verify(flotte, never()).creerVehicule(any(), any());
    }

    @Test
    @DisplayName("modifier un véhicule en réutilisant un document déjà stocké dans un autre champ → 400")
    void modifierVehiculeCollisionAvecChampInchange() {
        when(partenaires.findByAuthUserId("u-part"))
                .thenReturn(Mono.just(partenaire(StatutPartenaire.APPROUVE, true)));
        UUID vehicule = UUID.randomUUID();

        // Le véhicule stocké a déjà "doc-cg" en carte grise (posée/validée par l'admin).
        com.restart.delivery_service.entities.Vehicule v =
                new com.restart.delivery_service.entities.Vehicule();
        v.setId(vehicule);
        v.setPartenaireId(partId);
        v.setCarteGriseRef("doc-cg");
        when(vehicules.findById(vehicule)).thenReturn(Mono.just(v));

        // Le partenaire laisse la carte grise inchangée mais pose le MÊME document en
        // vignette : collision sur l'état résultant, même si la vignette « change ».
        VehiculeDuPartenaire req = new VehiculeDuPartenaire(
                "MOTO", "AB-123-CD", 500, null, "doc-cg", "doc-cg", null);

        StepVerifier.create(service.modifierVehicule("u-part", vehicule, req))
                .expectErrorSatisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST))
                .verify();

        verify(media, never()).exigerProprietaire(any(), any());
        verify(vehicules, never()).majExploitationDuPartenaire(any(), any(), any(), any(), any(),
                any(), any(), any(), any());
    }
}
