package com.restart.market_service.dto.response;

/**
 * Une image de la galerie « affiches » d'une boutique, prete a afficher.
 *
 * <p>{@code documentId} est la reference brute (media-service) ; {@code url} est
 * le lien SIGNE (quinze minutes), pose a la lecture. Meme principe que le logo
 * et la couverture.
 */
public record ImageVitrineResponse(String documentId, String url) {
}
