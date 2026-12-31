package com.restart.media_service.service.impl;

import com.restart.media_service.service.ImageCompressionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Iterator;

/**
 * Implémentation du service de compression d'images
 * Optimise le stockage en réduisant la taille des fichiers
 */
@Service
@RefreshScope
@Slf4j
public class ImageCompressionServiceImpl implements ImageCompressionService {

    @Value("${media.compression.default-quality:0.85}")
    private float defaultQuality;

    @Value("${media.thumbnail.max-image-width:4096}")
    private int maxImageWidth;

    @Value("${media.thumbnail.max-image-height:4096}")
    private int maxImageHeight;

    /* Qualité JPEG du ré-encodage des images publiques : haute pour limiter le
     * flou sur le texte et les contours d'un logo ou d'une affiche, là où la
     * compression des pièces privées vise 0.85. Le but n'est pas de gagner des
     * octets mais de ne garder que les pixels. */
    private static final float QUALITE_REENCODAGE_PUBLIC = 0.92f;

    @Override
    public Mono<byte[]> compressImage(byte[] imageContent) {
        return compressImage(imageContent, defaultQuality);
    }

    @Override
    public Mono<byte[]> compressImage(byte[] imageContent, float quality) {
        return Mono.fromCallable(() -> {
            try {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageContent));
                if (image == null) {
                    log.warn("Not a valid image, skipping compression");
                    return imageContent;
                }

                // Obtenir le writer JPEG
                Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
                if (!writers.hasNext()) {
                    log.warn("No JPEG writer available");
                    return imageContent;
                }

                ImageWriter writer = writers.next();
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageOutputStream ios = ImageIO.createImageOutputStream(baos);
                writer.setOutput(ios);

                // Configurer la compression
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(quality);
                }

                // Écrire l'image compressée
                writer.write(null, new IIOImage(image, null, null), param);

                ios.close();
                writer.dispose();

                byte[] compressedBytes = baos.toByteArray();
                
                float compressionRatio = (1 - (float) compressedBytes.length / imageContent.length) * 100;
                log.debug("Image compressed - original: {} bytes, compressed: {} bytes, ratio: {:.2f}%",
                    imageContent.length, compressedBytes.length, compressionRatio);

                return compressedBytes;

            } catch (Exception e) {
                log.error("Failed to compress image", e);
                return imageContent;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<byte[]> resizeIfNeeded(byte[] imageContent, int maxWidth, int maxHeight) {
        return Mono.fromCallable(() -> {
            try {
                BufferedImage originalImage = ImageIO.read(new ByteArrayInputStream(imageContent));
                if (originalImage == null) {
                    return imageContent;
                }

                int width = originalImage.getWidth();
                int height = originalImage.getHeight();

                // Vérifier si redimensionnement nécessaire
                if (width <= maxWidth && height <= maxHeight) {
                    log.debug("Image within limits - {}x{}", width, height);
                    return imageContent;
                }

                // Calculer nouvelles dimensions
                double ratio = Math.min(
                    (double) maxWidth / width,
                    (double) maxHeight / height
                );

                int newWidth = (int) (width * ratio);
                int newHeight = (int) (height * ratio);

                // Redimensionner
                BufferedImage resizedImage = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_RGB);
                Graphics2D g2d = resizedImage.createGraphics();
                
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                
                g2d.drawImage(originalImage, 0, 0, newWidth, newHeight, null);
                g2d.dispose();

                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(resizedImage, "jpg", baos);
                byte[] resizedBytes = baos.toByteArray();

                log.info("Image resized - original: {}x{}, resized: {}x{}", width, height, newWidth, newHeight);

                return resizedBytes;

            } catch (Exception e) {
                log.error("Failed to resize image", e);
                return imageContent;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<byte[]> reencoderImagePublique(byte[] imageContent, String mimeType) {
        return Mono.fromCallable(() -> {
            try {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageContent));
                if (image == null) {
                    // Format non décodable (webp sous le JDK). On rend l'original :
                    // le contrôle des octets magiques en amont a déjà confirmé un
                    // vrai conteneur image, et l'analyse de netteté refusera de
                    // toute façon une image publique illisible. Voir javadoc de
                    // l'interface.
                    log.warn("Image publique non décodable par ImageIO ({}) : ré-encodage ignoré", mimeType);
                    return imageContent;
                }

                String format = choisirFormatDeReencodage(mimeType, image);
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                if ("png".equals(format)) {
                    // PNG sans perte : bords nets d'un logo, transparence préservée.
                    ImageIO.write(image, "png", baos);
                } else {
                    ecrireJpegHauteQualite(image, baos);
                }

                byte[] reencode = baos.toByteArray();
                if (reencode.length == 0) {
                    log.warn("Ré-encodage ({}) a produit 0 octet : on garde l'original", format);
                    return imageContent;
                }
                log.info("Image publique ré-encodée en {} : {} -> {} octets",
                    format, imageContent.length, reencode.length);
                return reencode;

            } catch (Exception e) {
                // Échec imprévu après un décodage réussi (très rare) : on rend
                // l'original plutôt que de faire échouer un envoi déjà validé par
                // le scan de type réel. Le fichier n'est alors pas « neutralisé »,
                // mais il est bien une image.
                log.error("Ré-encodage de l'image publique échoué : on garde l'original", e);
                return imageContent;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * Choisit le format de sortie du ré-encodage.
     *
     * <p>PNG sans perte dès qu'il y a de la transparence (un logo), ou quand la
     * source est un PNG/GIF — ces images ont des aplats et du texte nets qu'un
     * JPEG floute. JPEG haute qualité pour le reste (des photos), où le PNG
     * gonflerait inutilement le poids.
     */
    private String choisirFormatDeReencodage(String mimeType, BufferedImage image) {
        if (image.getColorModel().hasAlpha()) {
            return "png";
        }
        String type = mimeType == null ? "" : mimeType.toLowerCase();
        if (type.contains("png") || type.contains("gif")) {
            return "png";
        }
        return "jpg";
    }

    /**
     * Écrit l'image en JPEG à {@link #QUALITE_REENCODAGE_PUBLIC}.
     *
     * <p>Le JPEG n'a pas de canal alpha : une image transparente est d'abord
     * aplatie sur un fond blanc, sinon la transparence deviendrait du noir. En
     * pratique {@link #choisirFormatDeReencodage} oriente déjà les images à
     * alpha vers le PNG ; ce garde-fou couvre les cas où une image sans type
     * clair arrive ici malgré tout.
     */
    private void ecrireJpegHauteQualite(BufferedImage image, ByteArrayOutputStream baos) throws Exception {
        BufferedImage rgb = image;
        if (image.getColorModel().hasAlpha()) {
            rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            g.drawImage(image, 0, 0, null);
            g.dispose();
        }

        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            // Pas d'écrivain paramétrable : repli sur l'écriture simple.
            ImageIO.write(rgb, "jpg", baos);
            return;
        }
        ImageWriter writer = writers.next();
        ImageOutputStream ios = ImageIO.createImageOutputStream(baos);
        writer.setOutput(ios);
        ImageWriteParam param = writer.getDefaultWriteParam();
        if (param.canWriteCompressed()) {
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITE_REENCODAGE_PUBLIC);
        }
        writer.write(null, new IIOImage(rgb, null, null), param);
        ios.close();
        writer.dispose();
    }
}
