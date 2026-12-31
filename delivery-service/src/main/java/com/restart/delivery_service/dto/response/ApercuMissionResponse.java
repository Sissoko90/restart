package com.restart.delivery_service.dto.response;

import java.util.UUID;

/**
 * L'aperçu d'une mission OFFERTE, tel qu'un livreur le voit AVANT d'accepter —
 * volontairement GROSSIER : rien qui identifie l'acheteur.
 *
 * <h2>Pourquoi un aperçu, et pas {@link LivraisonResponse}</h2>
 *
 * Une offre est DIFFUSÉE à plusieurs candidats à la fois ; aucun d'eux n'a encore
 * pris la course. Leur montrer le destinataire, son téléphone, son adresse exacte,
 * ses coordonnées ou l'identité de l'acheteur exposerait des données personnelles
 * à des gens qui ne livreront pas. L'aperçu ne porte que ce qui aide à DÉCIDER :
 * d'où vers quelle ville/commune, la distance, la rémunération. Les détails précis
 * (adresse, destinataire, téléphone, point GPS) n'apparaissent qu'APRÈS acceptation,
 * dans {@code mesMissions} / {@code voir}, réservés au livreur AFFECTÉ.
 */
public record ApercuMissionResponse(
        UUID id,
        String reference,
        String statut,
        String typePrestation,
        int priorite,
        Collecte collecte,
        Destination destination,
        Long distanceEstimeeM,
        Long dureeEstimeeS,
        Long remunerationPartenaire,
        String devise) {

    /** Le point de départ, à la maille ville (pas l'adresse de la boutique). */
    public record Collecte(String pays, String ville) {
    }

    /** La zone d'arrivée, à la maille ville/commune (ni adresse, ni destinataire). */
    public record Destination(String pays, String ville, String commune) {
    }
}
