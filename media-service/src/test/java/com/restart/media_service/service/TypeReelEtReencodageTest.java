package com.restart.media_service.service;

import com.restart.media_service.enums.SecurityThreatType;
import com.restart.media_service.service.impl.ImageCompressionServiceImpl;
import com.restart.media_service.service.impl.MalwareDetectionServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le VRAI type d'un fichier, et le ré-encodage des images publiques.
 *
 * <h2>Les deux défauts gardés ici</h2>
 *
 * <p><b>1. La validation de type se fiait à l'en-tête multipart.</b> Un HTML, un
 * SVG ou un fichier arbitraire annonçant {@code image/png} passait, et — pour
 * les images publiques, servies telles quelles depuis MinIO — était livré au
 * navigateur avec ce type. On confronte désormais le contenu au type déclaré :
 * octets magiques, puis décodage {@code ImageIO}.
 *
 * <p><b>2. Les images publiques étaient stockées telles quelles.</b> Un fichier
 * qui se décode comme une image valide peut malgré tout transporter une charge
 * annexe (polyglotte, métadonnées). Les images publiques sont maintenant
 * ré-encodées : seuls les pixels survivent.
 */
@DisplayName("Le vrai type et le ré-encodage des images publiques")
class TypeReelEtReencodageTest {

    private MalwareDetectionServiceImpl malware;
    private ImageCompressionServiceImpl compression;

    @BeforeEach
    void setUp() {
        malware = new MalwareDetectionServiceImpl();
        compression = new ImageCompressionServiceImpl();
        ReflectionTestUtils.setField(compression, "defaultQuality", 0.85f);
        ReflectionTestUtils.setField(compression, "maxImageWidth", 4096);
        ReflectionTestUtils.setField(compression, "maxImageHeight", 4096);
    }

    private byte[] imageReelle(String format) throws Exception {
        BufferedImage image = new BufferedImage(120, 80, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 120, 80);
        g.setColor(Color.BLACK);
        g.drawString("LOGO", 20, 40);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, format, out);
        return out.toByteArray();
    }

    // ==================================================================
    @Nested
    @DisplayName("Le scan confronte le contenu au type déclaré")
    class VraiType {

        @Test
        @DisplayName("un HTML déclaré image/png est refusé comme fausse image")
        void htmlDeguiseEnPng() {
            byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);

            var scan = malware.scanFile(html, "image/png", "innocent.png").block();

            assertThat(scan).isNotNull();
            assertThat(scan.passed())
                    .withFailMessage("un HTML annoncé image/png passe : il sera servi tel quel "
                            + "depuis le stockage")
                    .isFalse();
            assertThat(scan.threats()).contains(SecurityThreatType.FAKE_IMAGE_CONTENT);
        }

        @Test
        @DisplayName("un vrai PNG déclaré image/png passe")
        void vraiPng() throws Exception {
            var scan = malware.scanFile(imageReelle("png"), "image/png", "logo.png").block();

            assertThat(scan).isNotNull();
            assertThat(scan.passed()).isTrue();
        }

        @Test
        @DisplayName("un vrai JPEG déclaré image/jpeg passe")
        void vraiJpeg() throws Exception {
            var scan = malware.scanFile(imageReelle("jpg"), "image/jpeg", "photo.jpg").block();

            assertThat(scan).isNotNull();
            assertThat(scan.passed()).isTrue();
        }

        @Test
        @DisplayName("un vrai PNG déclaré image/jpeg est refusé (octets magiques)")
        void pngDeclareJpeg() throws Exception {
            var scan = malware.scanFile(imageReelle("png"), "image/jpeg", "piege.jpg").block();

            assertThat(scan).isNotNull();
            assertThat(scan.passed())
                    .withFailMessage("le contenu ne porte pas la signature du type déclaré, "
                            + "mais le scan l'accepte")
                    .isFalse();
            assertThat(scan.threats()).contains(SecurityThreatType.FAKE_IMAGE_CONTENT);
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Le ré-encodage ne garde que les pixels")
    class Reencodage {

        @Test
        @DisplayName("un polyglotte PNG + charge annexe perd sa charge au ré-encodage")
        void polyglottePerdSaCharge() throws Exception {
            byte[] png = imageReelle("png");
            byte[] marqueur = "<script>CHARGE_MALVEILLANTE()</script>".getBytes(StandardCharsets.UTF_8);
            // Un vrai PNG (signature valide, décodable) AVEC une charge ajoutée :
            // il passe le scan de type, c'est le ré-encodage qui doit l'assainir.
            ByteArrayOutputStream polyglotte = new ByteArrayOutputStream();
            polyglotte.write(png);
            polyglotte.write(marqueur);

            byte[] reencode = compression.reencoderImagePublique(
                    polyglotte.toByteArray(), "image/png").block();

            assertThat(reencode).isNotNull();
            // La charge annexe a disparu...
            assertThat(indexDe(reencode, marqueur))
                    .withFailMessage("la charge ajoutée survit au ré-encodage : elle serait "
                            + "servie au navigateur")
                    .isEqualTo(-1);
            // ...et le résultat reste une image décodable.
            assertThat(ImageIO.read(new ByteArrayInputStream(reencode))).isNotNull();
        }

        @Test
        @DisplayName("des octets non décodables sont rendus inchangés (webp, formats hors JVM)")
        void nonDecodableRenduTelQuel() {
            byte[] inconnu = {1, 2, 3, 4, 5, 6, 7, 8};

            byte[] resultat = compression.reencoderImagePublique(inconnu, "image/webp").block();

            assertThat(resultat)
                    .withFailMessage("lever ou altérer ici casserait un webp légitime ; le refus "
                            + "d'une image publique illisible est pris en aval")
                    .isEqualTo(inconnu);
        }
    }

    /** Indice de la première occurrence de {@code motif} dans {@code source}, ou -1. */
    private int indexDe(byte[] source, byte[] motif) {
        outer:
        for (int i = 0; i <= source.length - motif.length; i++) {
            for (int j = 0; j < motif.length; j++) {
                if (source[i + j] != motif[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
