package com.restart.geo_service.dto.response;

/**
 * Une suggestion d'adresse rendue par le géocodage (autocomplétion au passage en
 * caisse). L'utilisateur tape, choisit une suggestion, et la carte se recentre
 * sur {@code lat}/{@code lng} ; il affine ensuite le point à la main.
 *
 * @param libelle le nom court affiché en tête (quartier, rue, lieu)
 * @param detail  le complément (ville, région, pays) pour lever l'ambiguïté
 * @param lat     latitude du lieu
 * @param lng     longitude du lieu
 * @param type    nature OSM du lieu (street, district, city…), pour l'icône
 */
public record AdresseSuggereeResponse(
        String libelle,
        String detail,
        double lat,
        double lng,
        String type) {
}
