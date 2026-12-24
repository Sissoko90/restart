package com.restart.market_service.service.impl;

import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.response.BoutiqueResponse;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Signe le logo et la couverture d'une ou plusieurs boutiques, en UN appel.
 *
 * <h2>Pourquoi apres le mapping, et groupe</h2>
 *
 * Le mapper ne connait que les identifiants de document ; seule media-service
 * peut en faire des liens affichables. Une page de boutiques en demanderait
 * autant d'appels qu'elle a d'images : on collecte donc TOUS les identifiants
 * de la page et on les signe en un seul appel, comme les photos de produit.
 *
 * <h2>Fail-open</h2>
 *
 * {@link ClientMedia#liensSignes} rend une carte VIDE si media-service ne repond
 * pas : une image non signee devient simplement {@code null}, la boutique
 * s'affiche sans elle. Une vitrine sans logo vaut mieux qu'une vitrine en panne.
 */
final class ImagesBoutique {

    private ImagesBoutique() {
    }

    /** Signe les images d'une seule boutique. */
    static Mono<BoutiqueResponse> signer(ClientMedia media, BoutiqueResponse boutique) {
        return signer(media, List.of(boutique)).map(liste -> liste.get(0));
    }

    /** Signe les images de toute une liste, en un seul appel a media-service. */
    static Mono<List<BoutiqueResponse>> signer(ClientMedia media, List<BoutiqueResponse> boutiques) {
        if (boutiques.isEmpty()) {
            return Mono.just(boutiques);
        }
        List<String> identifiants = boutiques.stream()
                .flatMap(b -> Stream.of(b.logoDocumentId(), b.couvertureDocumentId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (identifiants.isEmpty()) {
            return Mono.just(boutiques);
        }
        return media.liensSignes(identifiants).map(liens -> boutiques.stream()
                .map(b -> b.avecImages(
                        b.logoDocumentId() == null ? null : liens.get(b.logoDocumentId()),
                        b.couvertureDocumentId() == null ? null : liens.get(b.couvertureDocumentId())))
                .toList());
    }
}
