package com.restart.geo_service.dto.response;

import java.util.Map;

/**
 * L'adresse du carnet vue comme SOURCE DE VÉRITÉ pour un calcul de livraison
 * côté serveur (appel interne d'order-service). On ne renvoie que ce dont la
 * facturation a besoin : le pays, le point GPS d'autorité et les niveaux
 * administratifs ({position→valeur}) — jamais le destinataire/téléphone, qui ne
 * concernent pas le tarif.
 *
 * <p>But : lier le point TARIFÉ à l'adresse réellement livrée, au lieu de faire
 * confiance à des coordonnées posées dans le corps de la requête du client.
 */
public record AdresseAutoriteResponse(
        String paysCode,
        Double latitude,
        Double longitude,
        Map<String, String> niveaux) {
}
