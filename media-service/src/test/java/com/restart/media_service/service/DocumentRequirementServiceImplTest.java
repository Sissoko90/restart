package com.restart.media_service.service;

import com.restart.media_service.dto.response.StatutVendeurResponse;
import com.restart.media_service.dto.response.UserDocumentStatusResponse;
import com.restart.media_service.entity.DocumentRoleRequirement;
import com.restart.media_service.entity.DocumentTypeConfig;
import com.restart.media_service.entity.MediaFile;
import com.restart.media_service.entity.UserDocumentRequirement;
import com.restart.media_service.enums.DocumentCategory;
import com.restart.media_service.enums.DocumentStatus;
import com.restart.media_service.enums.UserRole;
import com.restart.media_service.repository.DocumentRoleRequirementRepository;
import com.restart.media_service.repository.DocumentTypeConfigRepository;
import com.restart.media_service.repository.MediaFileRepository;
import com.restart.media_service.repository.UserDocumentRequirementRepository;
import com.restart.media_service.service.impl.DocumentRequirementServiceImpl;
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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Les exigences documentaires par utilisateur du média-service.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * <ul>
 *   <li>l'initialisation crée une exigence manquante (branche {@code switchIfEmpty})
 *       avec {@code completed=false} et {@code uploadAttempts=0}, et n'en recrée
 *       pas une déjà présente ;</li>
 *   <li>le statut agrège correctement total/complétés/en attente, le pourcentage,
 *       la liste des pièces obligatoires manquantes et {@code isComplete} ;</li>
 *   <li>{@code getMissingDocuments} filtre les pièces déjà complétées, mais garde
 *       les totaux calculés sur l'ensemble ;</li>
 *   <li>le statut vendeur n'est « prêt » que si <b>toutes</b> les pièces MERCHANT
 *       obligatoires sont SOUMISES, et un fichier rejeté ne compte pas pour soumis.</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("DocumentRequirementServiceImpl — exigences documentaires")
class DocumentRequirementServiceImplTest {

    private static final String USER = "user-1";

    @Mock private DocumentRoleRequirementRepository roleRequirementRepository;
    @Mock private DocumentTypeConfigRepository documentTypeConfigRepository;
    @Mock private UserDocumentRequirementRepository userDocumentRequirementRepository;
    @Mock private MediaFileRepository mediaFileRepository;

    private DocumentRequirementServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DocumentRequirementServiceImpl(
                roleRequirementRepository, documentTypeConfigRepository,
                userDocumentRequirementRepository, mediaFileRepository);
    }

    private DocumentRoleRequirement roleReq(String code, boolean mandatory) {
        return DocumentRoleRequirement.builder()
                .documentTypeCode(code).userRole(UserRole.DRIVER)
                .mandatory(mandatory).isActive(true).displayOrder(0).build();
    }

    private UserDocumentRequirement userReq(String code, boolean mandatory, boolean completed) {
        return UserDocumentRequirement.builder()
                .userId(USER).userRole(UserRole.DRIVER).documentTypeCode(code)
                .mandatory(mandatory).completed(completed)
                .uploadAttempts(0).rejectionCount(0).build();
    }

    private DocumentTypeConfig config(String code, boolean requiresNumber) {
        DocumentTypeConfig c = DocumentTypeConfig.builder()
                .code(code).displayName("Libellé " + code)
                .category(DocumentCategory.IDENTITY)
                .requiresNumber(requiresNumber)
                .requiresExpirationDate(false).requiresCategory(false)
                .isActive(true).build();
        c.setId("id-" + code);
        return c;
    }

    @Nested
    @DisplayName("Initialisation des exigences")
    class Initialisation {

        @Test
        @DisplayName("une exigence manquante est créée, facultative suivie du rôle, sans tentative")
        void creeExigenceManquante() {
            when(roleRequirementRepository.findByUserRoleAndIsActiveTrue(UserRole.DRIVER, true))
                    .thenReturn(Flux.just(roleReq("NATIONAL_ID", true)));
            when(userDocumentRequirementRepository.findByUserIdAndDocumentTypeCode(USER, "NATIONAL_ID"))
                    .thenReturn(Mono.empty());
            when(userDocumentRequirementRepository.save(any(UserDocumentRequirement.class)))
                    .thenAnswer(i -> Mono.just(i.getArgument(0)));

            StepVerifier.create(service.initializeUserDocumentRequirements(USER, UserRole.DRIVER))
                    .verifyComplete();

            ArgumentCaptor<UserDocumentRequirement> c =
                    ArgumentCaptor.forClass(UserDocumentRequirement.class);
            verify(userDocumentRequirementRepository).save(c.capture());
            UserDocumentRequirement cree = c.getValue();
            assertThat(cree.getUserId()).isEqualTo(USER);
            assertThat(cree.getDocumentTypeCode()).isEqualTo("NATIONAL_ID");
            assertThat(cree.getMandatory()).isTrue();
            assertThat(cree.getCompleted()).isFalse();
            assertThat(cree.getUploadAttempts()).isZero();
            assertThat(cree.getCreatedBy()).isEqualTo(USER);
        }

        @Test
        @DisplayName("une exigence déjà présente n'est pas recréée")
        void nePasRecreer() {
            when(roleRequirementRepository.findByUserRoleAndIsActiveTrue(UserRole.DRIVER, true))
                    .thenReturn(Flux.just(roleReq("NATIONAL_ID", true)));
            when(userDocumentRequirementRepository.findByUserIdAndDocumentTypeCode(USER, "NATIONAL_ID"))
                    .thenReturn(Mono.just(userReq("NATIONAL_ID", true, false)));

            StepVerifier.create(service.initializeUserDocumentRequirements(USER, UserRole.DRIVER))
                    .verifyComplete();

            verify(userDocumentRequirementRepository, never())
                    .save(any(UserDocumentRequirement.class));
        }
    }

    @Nested
    @DisplayName("Statut de complétion")
    class Statut {

        @Test
        @DisplayName("agrège total, complétés, en attente, pourcentage et pièces manquantes")
        void agregationComplete() {
            when(roleRequirementRepository.findByUserRoleAndIsActiveTrue(UserRole.DRIVER, true))
                    .thenReturn(Flux.empty()); // init ne fait rien
            when(userDocumentRequirementRepository.findByUserIdAndUserRole(USER, UserRole.DRIVER))
                    .thenReturn(Flux.just(
                            userReq("A", true, true),   // obligatoire + complété
                            userReq("B", true, false))); // obligatoire + manquant
            when(documentTypeConfigRepository.findByCode("A")).thenReturn(Mono.just(config("A", true)));
            when(documentTypeConfigRepository.findByCode("B")).thenReturn(Mono.just(config("B", false)));

            StepVerifier.create(service.getUserDocumentStatus(USER, UserRole.DRIVER))
                    .assertNext(r -> {
                        assertThat(r.getTotalRequired()).isEqualTo(2);
                        assertThat(r.getCompleted()).isEqualTo(1);
                        assertThat(r.getPending()).isEqualTo(1);
                        assertThat(r.getCompletionPercentage()).isEqualTo(50.0);
                        assertThat(r.getIsComplete()).isFalse();
                        assertThat(r.getMissingMandatory()).containsExactly("B");
                        assertThat(r.getRequirements()).hasSize(2);
                        UserDocumentStatusResponse.DocumentRequirementDetail detailA =
                                r.getRequirements().stream()
                                        .filter(d -> d.getDocumentTypeCode().equals("A"))
                                        .findFirst().orElseThrow();
                        assertThat(detailA.getDocumentTypeName()).isEqualTo("Libellé A");
                        assertThat(detailA.getRequiresNumber()).isTrue();
                        assertThat(detailA.getCompleted()).isTrue();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("aucune exigence : statut complet à 100 %")
        void aucuneExigence() {
            when(roleRequirementRepository.findByUserRoleAndIsActiveTrue(UserRole.DRIVER, true))
                    .thenReturn(Flux.empty());
            when(userDocumentRequirementRepository.findByUserIdAndUserRole(USER, UserRole.DRIVER))
                    .thenReturn(Flux.empty());

            StepVerifier.create(service.getUserDocumentStatus(USER, UserRole.DRIVER))
                    .assertNext(r -> {
                        assertThat(r.getTotalRequired()).isZero();
                        assertThat(r.getIsComplete()).isTrue();
                        assertThat(r.getCompletionPercentage()).isEqualTo(100.0);
                        assertThat(r.getRequirements()).isEmpty();
                        assertThat(r.getMissingMandatory()).isEmpty();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("getMissingDocuments ne rend que les pièces incomplètes mais garde les totaux")
        void seulementManquants() {
            when(roleRequirementRepository.findByUserRoleAndIsActiveTrue(UserRole.DRIVER, true))
                    .thenReturn(Flux.empty());
            when(userDocumentRequirementRepository.findByUserIdAndUserRole(USER, UserRole.DRIVER))
                    .thenReturn(Flux.just(
                            userReq("A", true, true),
                            userReq("B", true, false)));
            when(documentTypeConfigRepository.findByCode("B")).thenReturn(Mono.just(config("B", false)));

            StepVerifier.create(service.getMissingDocuments(USER, UserRole.DRIVER))
                    .assertNext(r -> {
                        // La liste détaillée est filtrée : seule B (incomplète) y figure.
                        assertThat(r.getRequirements()).hasSize(1);
                        assertThat(r.getRequirements().get(0).getDocumentTypeCode()).isEqualTo("B");
                        // Mais les totaux restent calculés sur l'ensemble des exigences.
                        assertThat(r.getTotalRequired()).isEqualTo(2);
                        assertThat(r.getCompleted()).isEqualTo(1);
                    })
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Statut vendeur (pièces MERCHANT obligatoires)")
    class Vendeur {

        private MediaFile fichier(String code, DocumentStatus statut) {
            return MediaFile.builder().documentTypeCode(code).status(statut).build();
        }

        @Test
        @DisplayName("prêt=false tant qu'une pièce obligatoire n'est pas soumise")
        void nonPret() {
            when(roleRequirementRepository.findByUserRoleAndMandatoryAndIsActiveTrue(
                    UserRole.MERCHANT, true, true))
                    .thenReturn(Flux.just(
                            DocumentRoleRequirement.builder().documentTypeCode("NIF")
                                    .userRole(UserRole.MERCHANT).mandatory(true).isActive(true).build(),
                            DocumentRoleRequirement.builder().documentTypeCode("RCCM")
                                    .userRole(UserRole.MERCHANT).mandatory(true).isActive(true).build()));
            when(mediaFileRepository.findByUserId(USER))
                    .thenReturn(Flux.just(fichier("NIF", DocumentStatus.APPROVED)));
            when(documentTypeConfigRepository.findByCode("NIF"))
                    .thenReturn(Mono.just(config("NIF", true)));
            when(documentTypeConfigRepository.findByCode("RCCM"))
                    .thenReturn(Mono.just(config("RCCM", false)));

            StepVerifier.create(service.statutVendeur(USER))
                    .assertNext(r -> {
                        assertThat(r.pret()).isFalse();
                        assertThat(r.pieces()).hasSize(2);
                        StatutVendeurResponse.PieceVendeur nif = r.pieces().stream()
                                .filter(p -> p.code().equals("NIF")).findFirst().orElseThrow();
                        StatutVendeurResponse.PieceVendeur rccm = r.pieces().stream()
                                .filter(p -> p.code().equals("RCCM")).findFirst().orElseThrow();
                        assertThat(nif.soumise()).isTrue();
                        assertThat(nif.requiertNumero()).isTrue();
                        assertThat(nif.libelle()).isEqualTo("Libellé NIF");
                        assertThat(rccm.soumise()).isFalse();
                    })
                    .verifyComplete();
        }

        @Test
        @DisplayName("prêt=true quand toutes les pièces obligatoires sont soumises")
        void pret() {
            when(roleRequirementRepository.findByUserRoleAndMandatoryAndIsActiveTrue(
                    UserRole.MERCHANT, true, true))
                    .thenReturn(Flux.just(
                            DocumentRoleRequirement.builder().documentTypeCode("NIF")
                                    .userRole(UserRole.MERCHANT).mandatory(true).isActive(true).build()));
            when(mediaFileRepository.findByUserId(USER))
                    .thenReturn(Flux.just(fichier("NIF", DocumentStatus.UPLOADED)));
            when(documentTypeConfigRepository.findByCode("NIF"))
                    .thenReturn(Mono.just(config("NIF", true)));

            StepVerifier.create(service.statutVendeur(USER))
                    .assertNext(r -> assertThat(r.pret()).isTrue())
                    .verifyComplete();
        }

        @Test
        @DisplayName("un fichier rejeté ne compte pas comme soumis")
        void rejeteNonSoumis() {
            when(roleRequirementRepository.findByUserRoleAndMandatoryAndIsActiveTrue(
                    UserRole.MERCHANT, true, true))
                    .thenReturn(Flux.just(
                            DocumentRoleRequirement.builder().documentTypeCode("NIF")
                                    .userRole(UserRole.MERCHANT).mandatory(true).isActive(true).build()));
            when(mediaFileRepository.findByUserId(USER))
                    .thenReturn(Flux.just(fichier("NIF", DocumentStatus.REJECTED)));
            when(documentTypeConfigRepository.findByCode("NIF"))
                    .thenReturn(Mono.just(config("NIF", true)));

            StepVerifier.create(service.statutVendeur(USER))
                    .assertNext(r -> {
                        assertThat(r.pret()).isFalse();
                        assertThat(r.pieces().get(0).soumise()).isFalse();
                    })
                    .verifyComplete();
        }

        /**
         * Quand le type n'est plus au catalogue, {@code findByCode} rend un
         * {@code Mono} vide : la pièce est alors repliée sur son code comme
         * libellé, sans numéro requis ({@code defaultIfEmpty}).
         */
        @Test
        @DisplayName("un type absent du catalogue se replie sur son code")
        void typeAbsentSeReplieSurLeCode() {
            when(roleRequirementRepository.findByUserRoleAndMandatoryAndIsActiveTrue(
                    UserRole.MERCHANT, true, true))
                    .thenReturn(Flux.just(
                            DocumentRoleRequirement.builder().documentTypeCode("OBSOLETE")
                                    .userRole(UserRole.MERCHANT).mandatory(true).isActive(true).build()));
            when(mediaFileRepository.findByUserId(USER)).thenReturn(Flux.empty());
            when(documentTypeConfigRepository.findByCode("OBSOLETE")).thenReturn(Mono.empty());

            StepVerifier.create(service.statutVendeur(USER))
                    .assertNext(r -> {
                        StatutVendeurResponse.PieceVendeur piece = r.pieces().get(0);
                        assertThat(piece.code()).isEqualTo("OBSOLETE");
                        assertThat(piece.libelle()).isEqualTo("OBSOLETE");
                        assertThat(piece.requiertNumero()).isFalse();
                        assertThat(piece.soumise()).isFalse();
                    })
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Vérification de propriété des références (referencesValides)")
    class ReferencesValides {

        private MediaFile fichier(String id, String type, DocumentStatus statut) {
            MediaFile f = MediaFile.builder().documentTypeCode(type).status(statut).build();
            f.setId(id);
            f.setUserId(USER);
            return f;
        }

        @Test
        @DisplayName("ne confirme qu'une référence qui appartient au compte ET porte le bon type")
        void confirmeProprietaireEtType() {
            when(mediaFileRepository.findByUserId(USER)).thenReturn(Flux.just(
                    fichier("doc-piece", "PIECE_LIVREUR", DocumentStatus.UPLOADED),
                    fichier("doc-permis", "PERMIS_LIVREUR", DocumentStatus.APPROVED)));

            StepVerifier.create(service.referencesValides(USER, java.util.Map.of(
                            "doc-piece", "PIECE_LIVREUR",
                            "doc-permis", "PERMIS_LIVREUR")))
                    .assertNext(valides -> assertThat(valides)
                            .containsExactlyInAnyOrder("doc-piece", "doc-permis"))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un type attendu qui ne correspond pas au fichier n'est pas confirmé")
        void typeDifferentNonConfirme() {
            when(mediaFileRepository.findByUserId(USER)).thenReturn(Flux.just(
                    fichier("doc-piece", "PIECE_LIVREUR", DocumentStatus.UPLOADED)));

            // On exige une CARTE_GRISE sur un document qui est en réalité une pièce.
            StepVerifier.create(service.referencesValides(USER, java.util.Map.of(
                            "doc-piece", "CARTE_GRISE")))
                    .assertNext(valides -> assertThat(valides).isEmpty())
                    .verifyComplete();
        }

        @Test
        @DisplayName("une référence absente des fichiers du compte (tiers) n'est jamais confirmée")
        void referenceDautruiAbsente() {
            when(mediaFileRepository.findByUserId(USER)).thenReturn(Flux.just(
                    fichier("doc-piece", "PIECE_LIVREUR", DocumentStatus.UPLOADED)));

            StepVerifier.create(service.referencesValides(USER, java.util.Map.of(
                            "doc-piece", "PIECE_LIVREUR",
                            "doc-autrui", "PIECE_LIVREUR")))
                    .assertNext(valides -> assertThat(valides).containsExactly("doc-piece"))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un fichier rejeté ou supprimé ne confirme pas la référence")
        void fichierRejeteOuSupprimeExclu() {
            MediaFile rejete = fichier("doc-rejete", "PIECE_LIVREUR", DocumentStatus.REJECTED);
            MediaFile supprime = fichier("doc-supprime", "PERMIS_LIVREUR", DocumentStatus.APPROVED);
            supprime.setDeletedAt(java.time.LocalDateTime.now());
            when(mediaFileRepository.findByUserId(USER)).thenReturn(Flux.just(rejete, supprime));

            StepVerifier.create(service.referencesValides(USER, java.util.Map.of(
                            "doc-rejete", "PIECE_LIVREUR",
                            "doc-supprime", "PERMIS_LIVREUR")))
                    .assertNext(valides -> assertThat(valides).isEmpty())
                    .verifyComplete();
        }

        @Test
        @DisplayName("propriétaire vide ou références vides rendent une liste vide sans lecture")
        void entreeVideListeVide() {
            StepVerifier.create(service.referencesValides("  ", java.util.Map.of("doc", "PIECE_LIVREUR")))
                    .assertNext(valides -> assertThat(valides).isEmpty())
                    .verifyComplete();
            StepVerifier.create(service.referencesValides(USER, java.util.Map.of()))
                    .assertNext(valides -> assertThat(valides).isEmpty())
                    .verifyComplete();
            verify(mediaFileRepository, never()).findByUserId(anyString());
        }
    }
}
