package com.restart.market_service.dto.response;

import java.util.List;
import java.util.UUID;

/**
 * Une marque, telle qu'une vitrine ou l'administration la voit.
 *
 * <h2>{@code logoUrl} / {@code banniereUrl} / {@code galerie} sont SIGNES</h2>
 *
 * Le mapper ne connait que les identifiants de document ; seule media-service en
 * fait des liens affichables, poses APRES le mapping en un seul lot. Meme
 * principe que le logo et la couverture d'une boutique. Un record etant
 * immuable, on en rend une copie.
 */
public record MarqueResponse(
        UUID id,
        String nom,
        String slug,
        String logoDocumentId,
        String banniereDocumentId,
        String logoUrl,
        String banniereUrl,
        String histoire,
        String siteWeb,
        String facebook,
        String instagram,
        String whatsapp,
        String videoUrl,
        /** La galerie d'affiches (liens signes), vide hors vitrine d'une marque. */
        List<ImageVitrineResponse> galerie,
        Boolean actif,
        Integer position) {

    /** La meme marque, avec les liens signes de son logo et de sa banniere. */
    public MarqueResponse avecImages(String logoUrl, String banniereUrl) {
        return new MarqueResponse(id, nom, slug, logoDocumentId, banniereDocumentId,
                logoUrl, banniereUrl, histoire, siteWeb, facebook, instagram, whatsapp,
                videoUrl, galerie, actif, position);
    }

    /** La meme marque avec sa galerie (liens signes) remplacee. */
    public MarqueResponse avecGalerie(List<ImageVitrineResponse> galerie) {
        return new MarqueResponse(id, nom, slug, logoDocumentId, banniereDocumentId,
                logoUrl, banniereUrl, histoire, siteWeb, facebook, instagram, whatsapp,
                videoUrl, galerie, actif, position);
    }
}
