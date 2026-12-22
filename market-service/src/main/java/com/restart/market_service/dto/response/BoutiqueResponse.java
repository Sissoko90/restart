package com.restart.market_service.dto.response;

import com.restart.market_service.enums.StatutBoutique;

import java.time.LocalDateTime;
import java.util.List;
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
        /**
         * Liens SIGNES du logo et de la couverture, prets a afficher (nuls si
         * l'image est absente ou n'a pas pu etre signee). Poses APRES le mapping,
         * par {@code ImagesBoutique.signer} : media-service les signe pour quinze
         * minutes, comme les photos de produit. C'est ce que lit la vitrine
         * publique et la carte d'administration — jamais l'identifiant brut.
         */
        String logoUrl,
        String couvertureUrl,
        /* --- Identité de VITRINE (page signature). Publique. --- */
        String histoire,
        String siteWeb,
        String facebook,
        String instagram,
        String whatsapp,
        String videoUrl,
        /** La galerie d'affiches (liens signés), vide hors vitrine d'une boutique. */
        List<ImageVitrineResponse> galerie,
        StatutBoutique statut,
        String motifDecision,
        /** Version des CGV acceptees a l'ouverture (preuve). Nulle en vitrine publique. */
        String conditionsVersion,
        /** Date d'acceptation des CGV (preuve). Nulle en vitrine publique. */
        LocalDateTime conditionsAccepteesLe,
        LocalDateTime createdAt,
        /**
         * Position de la boutique (point d'où partent ses livraisons). Nulles tant
         * que le vendeur ne l'a pas posée. <b>PUBLIQUES</b> (conservées par
         * {@link #publique(BoutiqueResponse)}) : le passage en caisse en a besoin
         * pour mesurer la distance jusqu'au point de livraison.
         */
        Double latitude,
        Double longitude) {

    /** La meme boutique, sans son dossier administratif ni la preuve de consentement. */
    public static BoutiqueResponse publique(BoutiqueResponse complete) {
        return new BoutiqueResponse(complete.id(), null, complete.nom(), complete.description(),
                null, null, complete.pays(), complete.ville(), complete.adresse(),
                complete.telephone(), complete.email(), complete.logoDocumentId(),
                complete.couvertureDocumentId(), complete.logoUrl(), complete.couvertureUrl(),
                // L'identité de vitrine est PUBLIQUE : on la garde.
                complete.histoire(), complete.siteWeb(), complete.facebook(), complete.instagram(),
                complete.whatsapp(), complete.videoUrl(), complete.galerie(),
                complete.statut(), null,
                null, null,
                complete.createdAt(),
                // La position reste PUBLIQUE : le checkout en a besoin.
                complete.latitude(), complete.longitude());
    }

    /**
     * La meme boutique, avec les liens signes de ses images. Appele apres le
     * mapping, une fois media-service interroge. Un record etant immuable, on en
     * rend une copie.
     */
    public BoutiqueResponse avecImages(String logoUrl, String couvertureUrl) {
        return new BoutiqueResponse(id, authUserId, nom, description, rccm, nif, pays, ville,
                adresse, telephone, email, logoDocumentId, couvertureDocumentId,
                logoUrl, couvertureUrl,
                histoire, siteWeb, facebook, instagram, whatsapp, videoUrl, galerie,
                statut, motifDecision,
                conditionsVersion, conditionsAccepteesLe, createdAt,
                latitude, longitude);
    }

    /** La meme boutique avec sa galerie (liens signes) remplacee. */
    public BoutiqueResponse avecGalerie(List<ImageVitrineResponse> galerie) {
        return new BoutiqueResponse(id, authUserId, nom, description, rccm, nif, pays, ville,
                adresse, telephone, email, logoDocumentId, couvertureDocumentId,
                logoUrl, couvertureUrl,
                histoire, siteWeb, facebook, instagram, whatsapp, videoUrl, galerie,
                statut, motifDecision,
                conditionsVersion, conditionsAccepteesLe, createdAt,
                latitude, longitude);
    }
}
