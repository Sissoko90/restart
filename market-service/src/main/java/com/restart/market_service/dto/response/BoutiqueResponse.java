package com.restart.market_service.dto.response;

import com.restart.market_service.enums.StatutBoutique;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une boutique, telle que son proprietaire ou un moderateur la voit.
 *
 * <h2>{@code motifDecision} est RENDU</h2>
 *
 * C'est l'exception a la regle « aucun message interne ne franchit la
 * frontiere », et elle est voulue : un refus dont on ignore la cause se
 * represente a l'identique.
 *
 * <h2>Ce qui n'est PAS rendu dans la vitrine publique</h2>
 *
 * {@link #publique(BoutiqueResponse)} efface le RCCM, le NIF et le motif. Un
 * acheteur n'a pas a lire le dossier administratif d'un commercant.
 */
public record BoutiqueResponse(
        UUID id,
        /**
         * L'identifiant d'authentification du PROPRIETAIRE.
         *
         * <p>Rendu pour l'administration seule (elle y relie le compte, cf.
         * {@code compteAvecRoles}). <b>Nulle dans {@link #publique(BoutiqueResponse)}</b> :
         * un acheteur n'a pas a connaitre le sujet JWT d'un vendeur.
         */
        String authUserId,
        String nom,
        String description,
        String rccm,
        String nif,
        String pays,
        String ville,
        String adresse,
        String telephone,
        String email,
        String logoDocumentId,
        String couvertureDocumentId,
        StatutBoutique statut,
        String motifDecision,
        /** Version des CGV acceptees a l'ouverture (preuve). Nulle en vitrine publique. */
        String conditionsVersion,
        /** Date d'acceptation des CGV (preuve). Nulle en vitrine publique. */
        LocalDateTime conditionsAccepteesLe,
        LocalDateTime createdAt) {

    /** La meme boutique, sans son dossier administratif ni la preuve de consentement. */
    public static BoutiqueResponse publique(BoutiqueResponse complete) {
        return new BoutiqueResponse(complete.id(), null, complete.nom(), complete.description(),
                null, null, complete.pays(), complete.ville(), complete.adresse(),
                complete.telephone(), complete.email(), complete.logoDocumentId(),
                complete.couvertureDocumentId(), complete.statut(), null,
                null, null,
                complete.createdAt());
    }
}
