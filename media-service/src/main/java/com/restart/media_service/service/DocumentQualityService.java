package com.restart.media_service.service;

import reactor.core.publisher.Mono;

/**
 * Service de validation de qualité des documents
 * Vérifie que les documents sont lisibles et de qualité suffisante
 * Utilise des heuristiques pour détecter:
 * - Documents flous ou illisibles
 * - Résolution insuffisante
 * - Contraste trop faible
 * - Documents tronqués ou incomplets
 */
public interface DocumentQualityService {
    
    /**
     * Analyse la qualité d'un document image
     * @return Mono avec score de qualité (0-100) et lisibilité
     */
    Mono<QualityAnalysisResult> analyzeImageQuality(byte[] imageData, String mimeType);
    
    /**
     * Analyse la qualité d'un document PDF
     * @return Mono avec score de qualité et nombre de pages détectées
     */
    Mono<QualityAnalysisResult> analyzePdfQuality(byte[] pdfData);

    /**
     * Analyse la NETTETÉ seule d'une image (variance de Laplacien), sans juger le
     * contraste, la luminosité ni la résolution « document ».
     *
     * <p>Pour les images PUBLIQUES (logo, couverture, photo de produit) : un logo
     * clair sur fond blanc est légitime, mais une photo FLOUE ne doit pas finir
     * sur la vitrine. Ce contrôle ne garde donc que le flou, avec un seuil plus
     * permissif que celui des pièces scannées (une photo peut avoir un arrière-plan
     * volontairement flou sans être « floue »).
     */
    Mono<SharpnessResult> analyzeImageSharpness(byte[] imageData);

    /**
     * Résultat d'une analyse de netteté.
     *
     * @param decodable      l'image a pu être lue (sinon : corrompue / format non supporté)
     * @param variance       variance de Laplacien (plus haut = plus net)
     * @param netteSuffisante variance au-dessus du seuil configuré pour les images publiques
     */
    record SharpnessResult(boolean decodable, double variance, boolean netteSuffisante,
                           int width, int height) {}

    /**
     * Résultat de l'analyse de qualité
     */
    record QualityAnalysisResult(
        double qualityScore, // 0-100
        boolean isReadable,
        String rejectionReason, // Si qualityScore < seuil
        int width,
        int height,
        int pageCount // Pour PDFs
    ) {}
}
