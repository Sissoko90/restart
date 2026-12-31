package com.restart.setting_service.dto.response;

/**
 * Le thème/événement actuellement actif, pour l'endpoint PUBLIC.
 *
 * <p>{@code id} désigne un thème connu du frontend (« noel », « can »…) ;
 * {@code messageOverride} est un message optionnel à mettre en avant.
 */
public record ThemeActifResponse(String id, String messageOverride, String heroUrl) {
}
