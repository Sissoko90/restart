package com.restart.media_service.dto.response;

/**
 * Le contenu DÉCHIFFRÉ d'un document, prêt à être écrit dans la réponse HTTP.
 *
 * <p>Le service rend ce porteur plutôt qu'un {@code ResponseEntity<Flux<DataBuffer>>} :
 * ce dernier laissait l'encodeur réactif ambigu sur un corps de type
 * {@code Flux<DataBuffer>} et produisait un fichier VIDE. Le contrôleur écrit
 * donc les octets directement dans la réponse ({@code writeWith}), en posant
 * lui-même le type MIME, la longueur et le {@code Content-Disposition}.
 */
public record ContenuDocument(byte[] octets, String mimeType, String nomFichier) {
}
