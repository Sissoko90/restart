package com.restart.setting_service.service.impl;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.HeroImageRequest;
import com.restart.setting_service.dto.response.HeroImageResponse;
import com.restart.setting_service.entities.HeroImage;
import com.restart.setting_service.repositories.HeroImageRepository;
import com.restart.setting_service.service.IHeroImageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Les images du hero par défaut. Même mécanisme de signature que les bannières. */
@Service
@RequiredArgsConstructor
public class HeroImageServiceImpl implements IHeroImageService {

    private final HeroImageRepository images;
    private final ClientMedia media;

    @Override
    public Flux<HeroImageResponse> actives() {
        return images.actives()
                .map(HeroImageServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Flux<HeroImageResponse> toutes() {
        return images.toutes()
                .map(HeroImageServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    /** Signe les images en UN appel média (fail-open : carte vide = sans URL). */
    private Mono<List<HeroImageResponse>> signer(List<HeroImageResponse> liste) {
        List<String> ids = liste.stream()
                .map(HeroImageResponse::imageDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(ids).map(liens -> liste.stream()
                .map(h -> h.imageDocumentId() == null ? h : avecImageUrl(h, liens.get(h.imageDocumentId())))
                .toList());
    }

    private Mono<HeroImageResponse> signerUne(HeroImageResponse h) {
        return signer(List.of(h)).map(l -> l.get(0));
    }

    private static HeroImageResponse avecImageUrl(HeroImageResponse h, String url) {
        return new HeroImageResponse(h.id(), h.imageDocumentId(), url, h.titre(), h.lien(),
                h.actif(), h.ordre(), h.createdAt(), h.updatedAt());
    }

    @Override
    public Mono<HeroImageResponse> creer(HeroImageRequest demande) {
        LocalDateTime maintenant = LocalDateTime.now();
        HeroImage h = HeroImage.builder()
                .imageDocumentId(demande.imageDocumentId().trim())
                .titre(vide(demande.titre()))
                .lien(vide(demande.lien()))
                .actif(demande.actif() == null ? Boolean.TRUE : demande.actif())
                .ordre(demande.ordre() == null ? 0 : demande.ordre())
                .createdAt(maintenant)
                .updatedAt(maintenant)
                .build();
        return images.save(h).map(HeroImageServiceImpl::versReponse).flatMap(this::signerUne);
    }

    @Override
    public Mono<HeroImageResponse> modifier(UUID id, HeroImageRequest demande) {
        return images.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(h -> {
                    h.setImageDocumentId(demande.imageDocumentId().trim());
                    h.setTitre(vide(demande.titre()));
                    h.setLien(vide(demande.lien()));
                    h.setActif(demande.actif() == null ? h.getActif() : demande.actif());
                    h.setOrdre(demande.ordre() == null ? h.getOrdre() : demande.ordre());
                    h.setUpdatedAt(LocalDateTime.now());
                    return images.save(h);
                })
                .map(HeroImageServiceImpl::versReponse)
                .flatMap(this::signerUne);
    }

    @Override
    public Mono<Void> supprimer(UUID id) {
        return images.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(images::delete);
    }

    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    private static ResponseStatusException introuvable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Image de hero introuvable");
    }

    private static HeroImageResponse versReponse(HeroImage h) {
        return new HeroImageResponse(
                h.getId(), h.getImageDocumentId(), null, h.getTitre(), h.getLien(),
                Boolean.TRUE.equals(h.getActif()), h.getOrdre() == null ? 0 : h.getOrdre(),
                h.getCreatedAt(), h.getUpdatedAt());
    }
}
