package com.restart.order_service.dto.response;

import com.restart.order_service.enums.MotifRetour;
import com.restart.order_service.enums.StatutRetour;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Un retour, avec son arbitrage.
 *
 * <p>{@code decidePar} n'est rendu qu'a l'administration : l'acheteur a besoin
 * de savoir que Sankadi a tranche et pourquoi, pas QUI chez Sankadi. Nommer
 * l'agent expose une personne a la pression d'un vendeur mecontent.
 *
 * <p>{@code observationVendeur} (et ses preuves) est la version de la boutique.
 * Elle n'est rendue qu'a la boutique elle-meme et a l'administration — PAS a
 * l'acheteur : c'est une piece d'arbitrage versee a Sankadi, pas un debat
 * direct acheteur-vendeur. {@code observationVendeurPreuves} liste des
 * references media (jamais de binaire), vide quand il n'y en a pas.
 */
public record RetourResponse(
        UUID id,
        UUID commandeId,
        String numeroDeCommande,
        MotifRetour motif,
        String commentaire,
        StatutRetour statut,
        String decidePar,
        LocalDateTime decideLe,
        String motifDecision,
        LocalDateTime recuLe,
        Long montantRembourse,
        LocalDateTime rembourseLe,
        LocalDateTime demandeLe,
        String observationVendeur,
        LocalDateTime observationVendeurLe,
        List<String> observationVendeurPreuves) {
}
