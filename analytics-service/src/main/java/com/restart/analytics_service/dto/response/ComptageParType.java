package com.restart.analytics_service.dto.response;

/**
 * Un comptage d'evenements par type, pour la synthese admin.
 *
 * <p>Projection d'une ligne {@code GROUP BY type} : R2DBC associe les colonnes
 * {@code type} et {@code total} aux composants du record par leur nom.
 *
 * @param type  le libelle du type d'evenement (ProductViewed, ...)
 * @param total le nombre d'evenements de ce type sur la fenetre
 */
public record ComptageParType(String type, long total) {
}
