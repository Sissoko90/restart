package com.restart.media_service.service;

import com.restart.media_service.exception.StorageException;
import com.restart.media_service.service.impl.StorageServiceImpl;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import okhttp3.Headers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le service de stockage objet (MinIO) du média-service.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * <ul>
 *   <li>chaque opération nominale (dépôt, dépôt binaire, lecture, suppression,
 *       existence) délègue au bon appel MinIO et renvoie la valeur attendue ;</li>
 *   <li>chaque échec MinIO est traduit en {@link StorageException} <b>et</b>
 *       incrémente le compteur d'échec avec la bonne étiquette d'opération ;</li>
 *   <li>le lien signé est <b>borné à 15 minutes côté signataire</b>, vide pour un
 *       chemin absent, et retombe sur le vide (pas sur une erreur) en panne ;</li>
 *   <li>les méthodes de repli (stockage local chiffré) sont exercées via
 *       réflexion, puisque les annotations Resilience4j sont inertes en test.</li>
 * </ul>
 *
 * <p>Les annotations {@code @CircuitBreaker}/{@code @Retry} n'étant pas tissées
 * dans ce contexte unitaire, les méthodes de repli ne sont jamais déclenchées
 * par un échec réel : elles sont invoquées directement.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("StorageServiceImpl — stockage objet MinIO")
class StorageServiceImplTest {

    private static final String BUCKET = "test-bucket";

    @Mock private MinioClient minioClient;
    @Mock private UnifiedEncryptionService unifiedEncryptionService;
    @Mock private DocumentMetricsService documentMetricsService;

    private StorageServiceImpl service;

    @TempDir
    Path fallbackDir;

    @BeforeEach
    void setUp() {
        service = new StorageServiceImpl(minioClient, unifiedEncryptionService, documentMetricsService);
        ReflectionTestUtils.setField(service, "bucketName", BUCKET);
        ReflectionTestUtils.setField(service, "fallbackStoragePath", fallbackDir.toString());
    }

    private Flux<DataBuffer> contenu(byte[] bytes) {
        return Flux.just(new DefaultDataBufferFactory().wrap(bytes));
    }

    @Nested
    @DisplayName("Création du bucket au démarrage")
    class Bucket {

        @Test
        @DisplayName("un bucket absent est créé")
        void bucketAbsentCree() throws Exception {
            when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(false);

            Mono<Void> creation = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                    service, "createBucketIfNotExists");
            StepVerifier.create(creation).verifyComplete();

            verify(minioClient).makeBucket(any(MakeBucketArgs.class));
        }

        @Test
        @DisplayName("un bucket présent n'est pas recréé")
        void bucketPresentNonRecree() throws Exception {
            when(minioClient.bucketExists(any(BucketExistsArgs.class))).thenReturn(true);

            Mono<Void> creation = (Mono<Void>) ReflectionTestUtils.invokeMethod(
                    service, "createBucketIfNotExists");
            StepVerifier.create(creation).verifyComplete();

            verify(minioClient, never()).makeBucket(any(MakeBucketArgs.class));
        }
    }

    @Nested
    @DisplayName("Dépôt de fichier")
    class Depot {

        @Test
        @DisplayName("un dépôt réussi renvoie le nom assaini de l'objet")
        void depotReussi() throws Exception {
            when(minioClient.putObject(any(PutObjectArgs.class))).thenReturn(null);

            StepVerifier.create(service.uploadFile("ma piece.jpg", contenu(new byte[]{1, 2, 3}),
                            "image/jpeg", 3))
                    .assertNext(nom -> assertThat(nom).isEqualTo("ma_piece.jpg"))
                    .verifyComplete();

            verify(minioClient).putObject(any(PutObjectArgs.class));
            verify(documentMetricsService, never()).incrementStorageFailureCounter(any());
        }

        @Test
        @DisplayName("un échec de dépôt lève StorageException et compte un échec DEPOT")
        void depotEchoue() throws Exception {
            when(minioClient.putObject(any(PutObjectArgs.class)))
                    .thenThrow(new RuntimeException("MinIO down"));

            StepVerifier.create(service.uploadFile("x.jpg", contenu(new byte[]{1}), "image/jpeg", 1))
                    .expectError(StorageException.class)
                    .verify();

            verify(documentMetricsService).incrementStorageFailureCounter("DEPOT");
        }

        @Test
        @DisplayName("un dépôt binaire réussi renvoie le chemin assaini")
        void depotBinaireReussi() throws Exception {
            when(minioClient.putObject(any(PutObjectArgs.class))).thenReturn(null);

            StepVerifier.create(service.uploadFileFromBytes("dossier/cle.bin",
                            new byte[]{9, 9}, "application/octet-stream"))
                    .assertNext(chemin -> assertThat(chemin).isEqualTo("dossier_cle.bin"))
                    .verifyComplete();

            verify(minioClient).putObject(any(PutObjectArgs.class));
        }

        @Test
        @DisplayName("un dépôt binaire en échec lève StorageException et compte un échec DEPOT")
        void depotBinaireEchoue() throws Exception {
            when(minioClient.putObject(any(PutObjectArgs.class)))
                    .thenThrow(new RuntimeException("MinIO down"));

            StepVerifier.create(service.uploadFileFromBytes("k.bin", new byte[]{1}, "x"))
                    .expectError(StorageException.class)
                    .verify();

            verify(documentMetricsService).incrementStorageFailureCounter("DEPOT");
        }
    }

    @Nested
    @DisplayName("Lecture, suppression, existence")
    class Lecture {

        @Test
        @DisplayName("un téléchargement réussi renvoie les octets de l'objet")
        void telechargementReussi() throws Exception {
            byte[] attendus = {4, 5, 6, 7};
            GetObjectResponse reponse = new GetObjectResponse(
                    Headers.of(), BUCKET, "region", "fichier.bin",
                    new ByteArrayInputStream(attendus));
            when(minioClient.getObject(any(GetObjectArgs.class))).thenReturn(reponse);

            StepVerifier.create(service.downloadFile("fichier.bin"))
                    .assertNext(octets -> assertThat(octets).containsExactly(attendus))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un téléchargement en échec lève StorageException et compte un échec LECTURE")
        void telechargementEchoue() throws Exception {
            when(minioClient.getObject(any(GetObjectArgs.class)))
                    .thenThrow(new RuntimeException("absent"));

            StepVerifier.create(service.downloadFile("fichier.bin"))
                    .expectError(StorageException.class)
                    .verify();

            verify(documentMetricsService).incrementStorageFailureCounter("LECTURE");
        }

        @Test
        @DisplayName("une suppression réussie appelle removeObject")
        void suppressionReussie() throws Exception {
            StepVerifier.create(service.deleteFile("fichier.bin")).verifyComplete();
            verify(minioClient).removeObject(any(RemoveObjectArgs.class));
            verify(documentMetricsService, never()).incrementStorageFailureCounter(any());
        }

        @Test
        @DisplayName("une suppression en échec compte un échec SUPPRESSION")
        void suppressionEchoue() throws Exception {
            org.mockito.Mockito.doThrow(new RuntimeException("boom"))
                    .when(minioClient).removeObject(any(RemoveObjectArgs.class));

            StepVerifier.create(service.deleteFile("fichier.bin"))
                    .expectError(StorageException.class)
                    .verify();

            verify(documentMetricsService).incrementStorageFailureCounter("SUPPRESSION");
        }

        @Test
        @DisplayName("fileExists est vrai quand statObject ne lève pas")
        void existeVrai() throws Exception {
            when(minioClient.statObject(any(StatObjectArgs.class))).thenReturn(null);
            StepVerifier.create(service.fileExists("fichier.bin"))
                    .expectNext(true)
                    .verifyComplete();
        }

        @Test
        @DisplayName("fileExists est faux quand statObject lève")
        void existeFaux() throws Exception {
            when(minioClient.statObject(any(StatObjectArgs.class)))
                    .thenThrow(new RuntimeException("absent"));
            StepVerifier.create(service.fileExists("fichier.bin"))
                    .expectNext(false)
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Lien signé : la durée est bornée côté signataire")
    class LienSigne {

        @Test
        @DisplayName("un chemin nul renvoie un Mono vide")
        void cheminNul() {
            StepVerifier.create(service.genererLienSigne(null, java.time.Duration.ofMinutes(5)))
                    .verifyComplete();
        }

        @Test
        @DisplayName("un chemin vide renvoie un Mono vide")
        void cheminVide() {
            StepVerifier.create(service.genererLienSigne("   ", java.time.Duration.ofMinutes(5)))
                    .verifyComplete();
        }

        @Test
        @DisplayName("une durée excessive est ramenée à 15 minutes (900 s)")
        void dureeBornee() throws Exception {
            when(minioClient.getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class)))
                    .thenReturn("http://minio/signed");

            StepVerifier.create(service.genererLienSigne("obj.jpg", java.time.Duration.ofDays(7)))
                    .expectNext("http://minio/signed")
                    .verifyComplete();

            ArgumentCaptor<GetPresignedObjectUrlArgs> c =
                    ArgumentCaptor.forClass(GetPresignedObjectUrlArgs.class);
            verify(minioClient).getPresignedObjectUrl(c.capture());
            assertThat(c.getValue().expiry()).isEqualTo(900);
        }

        @Test
        @DisplayName("une durée nulle tombe aussi sur le plafond de 15 minutes")
        void dureeNulleBornee() throws Exception {
            when(minioClient.getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class)))
                    .thenReturn("http://minio/signed");

            StepVerifier.create(service.genererLienSigne("obj.jpg", null))
                    .expectNext("http://minio/signed")
                    .verifyComplete();

            ArgumentCaptor<GetPresignedObjectUrlArgs> c =
                    ArgumentCaptor.forClass(GetPresignedObjectUrlArgs.class);
            verify(minioClient).getPresignedObjectUrl(c.capture());
            assertThat(c.getValue().expiry()).isEqualTo(900);
        }

        @Test
        @DisplayName("une durée plus courte que le plafond est respectée")
        void dureeCourteRespectee() throws Exception {
            when(minioClient.getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class)))
                    .thenReturn("http://minio/signed");

            StepVerifier.create(service.genererLienSigne("obj.jpg", java.time.Duration.ofMinutes(5)))
                    .expectNext("http://minio/signed")
                    .verifyComplete();

            ArgumentCaptor<GetPresignedObjectUrlArgs> c =
                    ArgumentCaptor.forClass(GetPresignedObjectUrlArgs.class);
            verify(minioClient).getPresignedObjectUrl(c.capture());
            assertThat(c.getValue().expiry()).isEqualTo(300);
        }

        @Test
        @DisplayName("une panne de signature retombe sur le vide, pas sur une erreur")
        void panneRetombeSurVide() throws Exception {
            when(minioClient.getPresignedObjectUrl(any(GetPresignedObjectUrlArgs.class)))
                    .thenThrow(new RuntimeException("HMAC KO"));

            StepVerifier.create(service.genererLienSigne("obj.jpg", java.time.Duration.ofMinutes(5)))
                    .verifyComplete();
        }
    }

    @Nested
    @DisplayName("Repli sur stockage local chiffré (invoqué par réflexion)")
    class Repli {

        @Test
        @DisplayName("le repli du dépôt chiffre et sauvegarde en local")
        void repliDepot() {
            when(unifiedEncryptionService.encryptAndSaveToFallback(any(), any()))
                    .thenReturn(Mono.just("/local/chiffre.enc"));

            Mono<String> r = (Mono<String>) ReflectionTestUtils.invokeMethod(service,
                    "uploadFileFallback", "f.jpg", contenu(new byte[]{1, 2}),
                    "image/jpeg", 2L, new RuntimeException("panne"));
            StepVerifier.create(r).expectNext("/local/chiffre.enc").verifyComplete();
        }

        @Test
        @DisplayName("le repli du dépôt binaire chiffre et sauvegarde en local")
        void repliDepotBinaire() {
            when(unifiedEncryptionService.encryptAndSaveToFallback(any(), any()))
                    .thenReturn(Mono.just("/local/bin.enc"));

            Mono<String> r = (Mono<String>) ReflectionTestUtils.invokeMethod(service,
                    "uploadFileFromBytesFallback", "k.bin", new byte[]{7},
                    "x", new RuntimeException("panne"));
            StepVerifier.create(r).expectNext("/local/bin.enc").verifyComplete();
        }

        @Test
        @DisplayName("le repli de lecture renvoie les octets locaux si le fichier existe")
        void repliLectureFichierPresent() throws Exception {
            Path f = fallbackDir.resolve("present.bin");
            byte[] octets = {3, 1, 4, 1, 5};
            Files.write(f, octets);

            Mono<byte[]> r = (Mono<byte[]>) ReflectionTestUtils.invokeMethod(service,
                    "downloadFileFallback", "present.bin", new RuntimeException("panne"));
            StepVerifier.create(r)
                    .assertNext(b -> assertThat(b).containsExactly(octets))
                    .verifyComplete();
        }

        @Test
        @DisplayName("le repli de lecture lève StorageException si le fichier local est absent")
        void repliLectureFichierAbsent() {
            Mono<byte[]> r = (Mono<byte[]>) ReflectionTestUtils.invokeMethod(service,
                    "downloadFileFallback", "introuvable.bin", new RuntimeException("panne"));
            StepVerifier.create(r).expectError(StorageException.class).verify();
        }

        @Test
        @DisplayName("le repli de suppression efface le fichier local s'il existe")
        void repliSuppression() throws Exception {
            Path f = fallbackDir.resolve("aEffacer.bin");
            Files.write(f, new byte[]{1});

            Mono<Void> r = (Mono<Void>) ReflectionTestUtils.invokeMethod(service,
                    "deleteFileFallback", "aEffacer.bin", new RuntimeException("panne"));
            StepVerifier.create(r).verifyComplete();
            assertThat(Files.exists(f)).isFalse();
        }

        @Test
        @DisplayName("le repli de suppression ne lève pas si le fichier local est absent")
        void repliSuppressionAbsent() {
            Mono<Void> r = (Mono<Void>) ReflectionTestUtils.invokeMethod(service,
                    "deleteFileFallback", "deja-absent.bin", new RuntimeException("panne"));
            StepVerifier.create(r).verifyComplete();
        }
    }
}
