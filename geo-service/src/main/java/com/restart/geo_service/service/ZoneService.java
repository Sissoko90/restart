package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.PalierRequest;
import com.restart.geo_service.dto.request.ZoneRequest;
import com.restart.geo_service.dto.response.FraisLivraisonResponse;
import com.restart.geo_service.dto.response.PalierResponse;
import com.restart.geo_service.dto.response.ZoneResponse;
import com.restart.geo_service.enums.ModeTarif;
import com.restart.geo_service.exception.RefusExplique;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.repository.ZoneGeoRepository;
import com.restart.geo_service.repository.ZoneGeoRepository.ZoneTarif;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * Zones de livraison et résolution du frais par géofencing. Comme pour les
 * adresses, le pays doit être OUVERT (actif) — rien n'est codé en dur par pays.
 *
 * <h2>Résolution du frais</h2>
 *
 * La zone est trouvée par le point de LIVRAISON (la plus petite zone active qui
 * le contient). Son {@code mode} décide ensuite du calcul : FORFAIT (montant
 * fixe), PAR_KM (base + prix/km × distance, borné), PALIERS (grille par tranche
 * de distance). La distance se mesure DEPUIS la boutique ; sans origine fournie,
 * on retombe sur le forfait — jamais un frais nul trompeur.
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
        String mode = ModeTarif.depuis(req.mode()).name();
        return pays.findById(code)
                .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Pays inconnu")))
                .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                        ? Mono.just(p)
                        : Mono.error(RefusExplique.demandeInvalide("Ce pays n'est pas ouvert")))
                // 1) valider la géométrie (JSON lisible ET polygone topologiquement
                //    valide) ; 2) insérer. ST_GeomFromGeoJSON lève sur un JSON
                //    illisible → 400 ; estPolygoneValide rejette les anneaux dégénérés.
                .flatMap(p -> zones.estPolygoneValide(geojson)
                        .onErrorMap(DataAccessException.class,
                                e -> RefusExplique.demandeInvalide("Géométrie GeoJSON illisible"))
                        .flatMap(valide -> Boolean.TRUE.equals(valide)
                                ? Mono.empty()
                                : Mono.error(RefusExplique.demandeInvalide(
                                        "Géométrie invalide : un polygone valide est attendu"))))
                .then(Mono.defer(() -> {
                    String id = UUID.randomUUID().toString();
                    return zones.inserer(id, code, req.nom(), geojson, req.fraisLivraison(),
                                    req.devise(), mode, req.prixKm(), req.fraisMin(), req.fraisMax())
                            // Géométrie déjà validée : une violation ici est une
                            // contrainte d'entrée (p.ex. nom trop long) → 400.
                            .onErrorMap(DataIntegrityViolationException.class,
                                    e -> RefusExplique.demandeInvalide("Zone invalide"))
                            .then(insererPaliers(id, req))
                            .then(chargerReponse(id));
                }));
    }

    public Mono<List<ZoneResponse>> lister(String paysCode) {
        String code = (paysCode == null || paysCode.isBlank()) ? null : paysCode.trim().toUpperCase();
        return zones.lister(code).concatMap(this::versReponseAvecPaliers).collectList();
    }

    public Mono<Void> supprimer(String id) {
        return zones.supprimer(id).flatMap(n -> n == 0
                ? Mono.error(RefusExplique.introuvable("Zone introuvable"))
                : Mono.empty());
    }

    /**
     * Frais de livraison pour un point de livraison (lat/long) dans un pays ouvert,
     * mesuré depuis une origine facultative (la boutique). Sans origine, les modes
     * par distance retombent sur le forfait de la zone.
     */
    public Mono<FraisLivraisonResponse> resoudre(String paysCode, double latitude, double longitude,
                                                 Double originLat, Double originLng) {
        String code = paysCode.trim().toUpperCase();
        return zones.resoudre(code, longitude, latitude, originLng, originLat)
                .flatMap(z -> {
                    ModeTarif mode = ModeTarif.depuis(z.mode());
                    if (mode == ModeTarif.PALIERS && z.distKm() != null) {
                        return zones.fraisPalier(z.id(), z.distKm())
                                .map(frais -> construire(z, frais))
                                .defaultIfEmpty(construire(z, null));
                    }
                    return Mono.just(construire(z, null));
                })
                .defaultIfEmpty(FraisLivraisonResponse.nonDesservi());
    }

    /* ----------------------------------------------------------- calcul du frais */

    /**
     * Compose la réponse : applique le mode de la zone. {@code fraisPalier} n'est
     * pertinent qu'en mode PALIERS (le frais de la tranche contenant la distance,
     * ou null si aucune ne la couvre → repli forfait).
     */
    private FraisLivraisonResponse construire(ZoneTarif z, BigDecimal fraisPalier) {
        ModeTarif mode = ModeTarif.depuis(z.mode());
        BigDecimal dist = z.distKm();
        BigDecimal frais = switch (mode) {
            case FORFAIT -> z.frais();
            case PAR_KM -> {
                if (dist == null) {
                    yield z.frais();
                }
                BigDecimal prix = z.prixKm() == null ? BigDecimal.ZERO : z.prixKm();
                BigDecimal brut = z.frais().add(prix.multiply(dist));
                if (z.fraisMin() != null && brut.compareTo(z.fraisMin()) < 0) {
                    brut = z.fraisMin();
                }
                if (z.fraisMax() != null && brut.compareTo(z.fraisMax()) > 0) {
                    brut = z.fraisMax();
                }
                yield brut;
            }
            case PALIERS -> (dist == null) ? z.frais() : (fraisPalier != null ? fraisPalier : z.frais());
        };
        BigDecimal fraisArrondi = frais == null ? null : frais.setScale(2, RoundingMode.HALF_UP);
        BigDecimal distAffichee = dist == null ? null : dist.setScale(2, RoundingMode.HALF_UP);
        return new FraisLivraisonResponse(true, z.id(), z.nom(), fraisArrondi, z.devise(),
                mode.name(), distAffichee);
    }

    /* ------------------------------------------------------------------ mapping */

    private Mono<Void> insererPaliers(String zoneId, ZoneRequest req) {
        if (ModeTarif.depuis(req.mode()) != ModeTarif.PALIERS
                || req.paliers() == null || req.paliers().isEmpty()) {
            return Mono.empty();
        }
        List<PalierRequest> ps = req.paliers();
        return Flux.range(0, ps.size())
                .concatMap(i -> {
                    PalierRequest p = ps.get(i);
                    return zones.insererPalier(UUID.randomUUID().toString(), zoneId,
                            p.distMinKm(), p.distMaxKm(), p.frais(), i);
                })
                .then();
    }

    private Mono<ZoneResponse> chargerReponse(String id) {
        return zones.parId(id).flatMap(this::versReponseAvecPaliers);
    }

    /** Une zone + sa grille de paliers (vide hors mode PALIERS, pour éviter une requête). */
    private Mono<ZoneResponse> versReponseAvecPaliers(ZoneGeoRepository.ZoneBrute b) {
        if (ModeTarif.depuis(b.mode()) != ModeTarif.PALIERS) {
            return Mono.just(versReponse(b, List.of()));
        }
        return zones.paliersDe(b.id())
                .map(p -> new PalierResponse(p.distMinKm(), p.distMaxKm(), p.frais()))
                .collectList()
                .map(paliers -> versReponse(b, paliers));
    }

    private ZoneResponse versReponse(ZoneGeoRepository.ZoneBrute b, List<PalierResponse> paliers) {
        return new ZoneResponse(b.id(), b.paysCode(), b.nom(),
                lireJson(b.geojson()), b.frais(), b.devise(), b.actif(),
                b.mode(), b.prixKm(), b.fraisMin(), b.fraisMax(), paliers);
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
