package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.ZoneRequest;
import com.restart.geo_service.dto.response.FraisLivraisonResponse;
import com.restart.geo_service.dto.response.ZoneResponse;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.repository.ZoneGeoRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

/**
 * Zones de livraison et résolution du frais par géofencing. Comme pour les
 * adresses, le pays doit être OUVERT (actif) — rien n'est codé en dur par pays.
 */
@Service
@RequiredArgsConstructor
public class ZoneService {

    private final ZoneGeoRepository zones;
    private final PaysRepository pays;
    private final ObjectMapper mapper;

    public Mono<ZoneResponse> creer(ZoneRequest req) {
        String code = req.paysCode().trim().toUpperCase();
        String geojson = geometrieEnTexte(req.geojson());
        return pays.findById(code)
                .switchIfEmpty(Mono.error(new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Pays inconnu")))
                .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                        ? Mono.just(p)
                        : Mono.error(new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Ce pays n'est pas ouvert")))
                // 1) valider la géométrie (JSON lisible ET polygone topologiquement
                //    valide) ; 2) insérer. ST_GeomFromGeoJSON lève sur un JSON
                //    illisible → 400 ; estPolygoneValide rejette les anneaux dégénérés.
                // DataAccessException : le pilote R2DBC traduit l'erreur PostGIS
                // (GeoJSON illisible) en exception Spring, PAS en io.r2dbc R2dbcException.
                .flatMap(p -> zones.estPolygoneValide(geojson)
                        .onErrorMap(DataAccessException.class, e -> new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Géométrie GeoJSON illisible"))
                        .flatMap(valide -> Boolean.TRUE.equals(valide)
                                ? Mono.empty()
                                : Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                        "Géométrie invalide : un polygone valide est attendu"))))
                .then(Mono.defer(() -> {
                    String id = UUID.randomUUID().toString();
                    return zones.inserer(id, code, req.nom(), geojson, req.fraisLivraison(), req.devise())
                            // Géométrie déjà validée : une violation ici est une
                            // contrainte d'entrée (p.ex. nom trop long) → 400.
                            .onErrorMap(DataIntegrityViolationException.class, e -> new ResponseStatusException(
                                    HttpStatus.BAD_REQUEST, "Zone invalide"))
                            .then(zones.parId(id));
                }))
                .map(this::versReponse);
    }

    public Mono<List<ZoneResponse>> lister(String paysCode) {
        String code = (paysCode == null || paysCode.isBlank()) ? null : paysCode.trim().toUpperCase();
        return zones.lister(code).map(this::versReponse).collectList();
    }

    public Mono<Void> supprimer(String id) {
        return zones.supprimer(id).flatMap(n -> n == 0
                ? Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND, "Zone introuvable"))
                : Mono.empty());
    }

    /** Frais de livraison pour un point (lat/long) dans un pays ouvert. */
    public Mono<FraisLivraisonResponse> resoudre(String paysCode, double latitude, double longitude) {
        String code = paysCode.trim().toUpperCase();
        return zones.resoudre(code, longitude, latitude)
                .map(z -> new FraisLivraisonResponse(true, z.id(), z.nom(), z.frais(), z.devise()))
                .defaultIfEmpty(FraisLivraisonResponse.nonDesservi());
    }

    private ZoneResponse versReponse(ZoneGeoRepository.ZoneBrute b) {
        return new ZoneResponse(b.id(), b.paysCode(), b.nom(),
                lireJson(b.geojson()), b.frais(), b.devise(), b.actif());
    }

    /** Accepte une géométrie GeoJSON ou un Feature (dont on extrait la géométrie). */
    private String geometrieEnTexte(JsonNode node) {
        JsonNode geom = (node != null && node.has("geometry")) ? node.get("geometry") : node;
        return mapper.writeValueAsString(geom);
    }

    private JsonNode lireJson(String s) {
        return (s == null) ? null : mapper.readTree(s);
    }
}
