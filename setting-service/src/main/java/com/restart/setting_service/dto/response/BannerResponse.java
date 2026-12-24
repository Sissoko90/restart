package com.restart.setting_service.dto.response;

/**
 * La bannière promotionnelle globale, assemblée depuis les réglages {@code banner.*}.
 *
 * <p>Endpoint PUBLIC dédié : il n'expose QUE la bannière, jamais les autres
 * réglages système. Un visiteur non connecté doit pouvoir la lire — c'est tout
 * l'intérêt d'une annonce globale — sans pour autant voir le reste de la
 * configuration, qui reste sous authentification.
 */
public record BannerResponse(boolean active, String message, String link, String tone) {
}
