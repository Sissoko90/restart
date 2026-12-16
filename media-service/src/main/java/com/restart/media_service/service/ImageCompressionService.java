package com.restart.media_service.service;

import reactor.core.publisher.Mono;

/**
 * Service de compression d'images pour optimiser le stockage
 */
public interface ImageCompressionService {

    /**
     * Compresse une image en réduisant la qualité
     * 
     * @param imageContent Contenu de l'image
     * @param quality Qualité (0.0 à 1.0)
     * @return Image compressée
     */
    Mono<byte[]> compressImage(byte[] imageContent, float quality);

    /**
     * Compresse une image avec qualité par défaut (0.85)
     * 
     * @param imageContent Contenu de l'image
     * @return Image compressée
     */
    Mono<byte[]> compressImage(byte[] imageContent);

    /**
     * Redimensionne une image si elle dépasse les dimensions max
     *
     * @param imageContent Contenu de l'image
     * @param maxWidth Largeur maximale
     * @param maxHeight Hauteur maximale
     * @return Image redimensionnée
     */
    Mono<byte[]> resizeIfNeeded(byte[] imageContent, int maxWidth, int maxHeight);

    /**
     * Ré-encode une image PUBLIQUE à partir de ses seuls pixels décodés.
     *
     * <h3>Pourquoi, et en quoi c'est différent de {@link #compressImage(byte[])}</h3>
     *
     * Les images publiques (logo, couverture, photo de produit) sont servies
     * <b>telles quelles</b> depuis MinIO, sans chiffrement ni filigrane. Un
     * fichier qui se décode comme une image valide peut malgré tout transporter
     * une charge annexe — un polyglotte PNG+HTML, des métadonnées EXIF
     * actives — qui serait alors livrée au navigateur. Ré-encoder ne garde que
     * la grille de pixels : la charge annexe et les métadonnées disparaissent,
     * et un éventuel polyglotte cesse d'en être un.
     *
     * <p>À la différence de la compression des pièces privées, le but n'est pas
     * de gagner des octets mais de <b>neutraliser</b> le fichier, en préservant
     * au mieux le rendu : le PNG et le GIF sont ré-encodés en PNG sans perte
     * (bords nets d'un logo, transparence), le reste en JPEG de haute qualité.
     *
     * <p>Si le format n'est pas décodable par la JVM (un webp sous JDK 17,
     * faute de lecteur), les octets sont rendus <b>inchangés</b> : lever ici
     * transformerait un refus déjà pris en aval (l'analyse de netteté refuse une
     * image publique illisible) en une erreur de stockage, et casserait un webp
     * légitime. Le contrôle des octets magiques, en amont, a déjà écarté un
     * non-image déguisé.
     *
     * @param imageContent le contenu de l'image, déjà confronté à son vrai type
     * @param mimeType     le type MIME déclaré, pour choisir le format de sortie
     * @return les octets ré-encodés, ou l'original si le format n'est pas décodable
     */
    Mono<byte[]> reencoderImagePublique(byte[] imageContent, String mimeType);
}
