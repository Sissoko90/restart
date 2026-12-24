package com.restart.setting_service.service;

import com.restart.setting_service.dto.request.ThemeConfigRequest;
import com.restart.setting_service.dto.response.ThemeActifResponse;
import com.restart.setting_service.dto.response.ThemeConfigResponse;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Les thèmes/événements saisonniers : thème actif (public) et configuration (admin). */
public interface IThemeService {

    /** Le thème actif MAINTENANT (actif + dans sa fenêtre), ou vide. */
    Mono<ThemeActifResponse> themeActif();

    /** Toutes les configurations enregistrées (pour l'administration). */
    Flux<ThemeConfigResponse> listerThemes();

    /** Crée ou met à jour la configuration d'un thème (upsert). */
    Mono<ThemeConfigResponse> configurerTheme(String id, ThemeConfigRequest demande);
}
