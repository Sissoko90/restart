package com.restart.setting_service.service.impl;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.ThemeConfigRequest;
import com.restart.setting_service.dto.response.ThemeActifResponse;
import com.restart.setting_service.dto.response.ThemeConfigResponse;
import com.restart.setting_service.entities.ThemeEvenement;
import com.restart.setting_service.repositories.ThemeEvenementRepository;
import com.restart.setting_service.service.IThemeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** Les thèmes/événements saisonniers. */
@Service
@RequiredArgsConstructor
public class ThemeServiceImpl implements IThemeService {

    private final ThemeEvenementRepository themes;
    private final ClientMedia media;

    @Override
    public Mono<ThemeActifResponse> themeActif() {
        // UN seul thème : le plus récemment configuré parmi les actifs dans leur
        // fenêtre. Deux actifs à la fois est une erreur d'administration.
        return themes.actifs(LocalDateTime.now())
                .next()
                .flatMap(t -> {
                    String hero = t.getHeroDocumentId();
                    if (hero == null) {
                        return Mono.just(new ThemeActifResponse(t.getId(), vide(t.getMessageOverride()), null));
                    }
                    return media.liensSignes(List.of(hero)).map(liens ->
                            new ThemeActifResponse(t.getId(), vide(t.getMessageOverride()), liens.get(hero)));
                });
    }

    @Override
    public Flux<ThemeConfigResponse> listerThemes() {
        return themes.findAll().collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Mono<ThemeConfigResponse> configurerTheme(String id, ThemeConfigRequest demande) {
        return themes.findById(id)
                .map(existant -> {
                    existant.markNotNew();
                    return appliquer(existant, demande);
                })
                .switchIfEmpty(Mono.fromSupplier(() -> appliquer(
                        ThemeEvenement.builder().id(id).build(), demande)))
                .flatMap(themes::save)
                .flatMap(t -> signer(List.of(t)).map(l -> l.get(0)));
    }

    /** Signe l'image de hero d'une liste de thèmes, en UN appel (fail-open). */
    private Mono<List<ThemeConfigResponse>> signer(List<ThemeEvenement> liste) {
        List<String> ids = liste.stream()
                .map(ThemeEvenement::getHeroDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Mono.just(liste.stream().map(t -> versReponse(t, null)).toList());
        }
        return media.liensSignes(ids).map(liens -> liste.stream()
                .map(t -> versReponse(t, t.getHeroDocumentId() == null ? null : liens.get(t.getHeroDocumentId())))
                .toList());
    }

    private static ThemeEvenement appliquer(ThemeEvenement t, ThemeConfigRequest d) {
        if (d.actif() != null) {
            t.setActif(d.actif());
        } else if (t.getActif() == null) {
            t.setActif(Boolean.FALSE);
        }
        t.setDebut(d.debut());
        t.setFin(d.fin());
        t.setMessageOverride(vide(d.messageOverride()));
        t.setHeroDocumentId(vide(d.heroDocumentId()));
        t.setUpdatedAt(LocalDateTime.now());
        return t;
    }

    private static String vide(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static ThemeConfigResponse versReponse(ThemeEvenement t, String heroUrl) {
        return new ThemeConfigResponse(
                t.getId(), Boolean.TRUE.equals(t.getActif()),
                t.getDebut(), t.getFin(), t.getMessageOverride(),
                t.getHeroDocumentId(), heroUrl, t.getUpdatedAt());
    }
}
