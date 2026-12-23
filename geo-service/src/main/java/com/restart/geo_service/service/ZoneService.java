package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.PalierRequest;
import com.restart.geo_service.dto.request.ZoneRequest;
import com.restart.geo_service.dto.response.FraisLivraisonResponse;
import com.restart.geo_service.dto.response.PalierResponse;
import com.restart.geo_service.dto.response.ZoneResponse;
import com.restart.geo_service.enums.ModeTarif;
import com.restart.geo_service.exception.RefusExplique;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.repository.UniteAdminRepository;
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
    private final UniteAdminRepository unitesRepo;
    private final PaysRepository pays;
    private final ObjectMapper mapper;

    private static final String DEF_POLYGONE = "POLYGONE";
    private static final String DEF_UNITES = "UNITES";

    public Mono<ZoneResponse> creer(ZoneRequest req) {
        String code = req.paysCode().trim().toUpperCase();
        String mode = ModeTarif.depuis(req.mode()).name();
        String typeDef = typeDefinition(req.typeDefinition());
        return pays.findById(code)
                .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Pays inconnu")))
                .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                        ? Mono.just(p)
                        : Mono.error(RefusExplique.demandeInvalide("Ce pays n'est pas ouvert")))
                // La géométrie dépend du mode : dessinée (POLYGONE) ou union des
                // unités choisies (UNITES). Dans les deux cas on aboutit à un
                // MultiPolygon résolu ensuite par le MÊME géofencing.
                .then(Mono.defer(() -> geojsonValide(req, code, typeDef)))
                .flatMap(geojson -> {
                    String id = UUID.randomUUID().toString();
                    return zones.inserer(id, code, req.nom(), geojson, req.fraisLivraison(),
                                    req.devise(), mode, req.prixKm(), req.fraisMin(), req.fraisMax(), typeDef)
                            // Géométrie déjà validée : une violation ici est une
                            // contrainte d'entrée (p.ex. nom trop long) → 400.
                            .onErrorMap(DataIntegrityViolationException.class,
                                    e -> RefusExplique.demandeInvalide("Zone invalide"))
                            .then(insererPaliers(id, req))
                            .then(insererUnites(id, req, typeDef))
                            .then(chargerReponse(id));
                });
    }

    /**
     * Édite une zone EXISTANTE. Même pipeline que {@link #creer} (pays ouvert,
     * géométrie recalculée selon le mode puis validée), mais on exige d'abord que
     * la zone existe (404 sinon), puis on met à jour la ligne et on REMPLACE
     * paliers et liens d'unités (suppression puis ré-insertion) pour refléter la
     * nouvelle définition — y compris un changement de mode (p.ex. PALIERS → FORFAIT)
     * ou de type (POLYGONE ↔ UNITES).
     */
    public Mono<ZoneResponse> modifier(String id, ZoneRequest req) {
        String code = req.paysCode().trim().toUpperCase();
        String mode = ModeTarif.depuis(req.mode()).name();
        String typeDef = typeDefinition(req.typeDefinition());
        return zones.parId(id)
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Zone introuvable")))
                .then(pays.findById(code)
                        .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Pays inconnu")))
                        .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                                ? Mono.just(p)
                                : Mono.error(RefusExplique.demandeInvalide("Ce pays n'est pas ouvert"))))
                .then(Mono.defer(() -> geojsonValide(req, code, typeDef)))
                .flatMap(geojson -> zones.modifier(id, code, req.nom(), geojson, req.fraisLivraison(),
                                req.devise(), mode, req.prixKm(), req.fraisMin(), req.fraisMax(), typeDef)
                        .onErrorMap(DataIntegrityViolationException.class,
                                e -> RefusExplique.demandeInvalide("Zone invalide"))
                        // Remplace les détails : on repart d'une table propre pour
                        // cette zone, puis on ré-insère selon le nouveau mode/type.
                        .then(zones.supprimerPaliers(id))
                        .then(zones.supprimerUnites(id))
                        .then(insererPaliers(id, req))
                        .then(insererUnites(id, req, typeDef))
                        .then(chargerReponse(id)));
    }

    /**
     * Le GeoJSON de la zone (selon le mode), validé : JSON lisible ET polygone
     * topologiquement valide. {@code ST_GeomFromGeoJSON} lève sur un JSON illisible
     * (→ 400) ; {@code estPolygoneValide} rejette les anneaux dégénérés. Partagé
     * par la création et l'édition.
     */
    private Mono<String> geojsonValide(ZoneRequest req, String code, String typeDef) {
        return geojsonPour(req, code, typeDef)
                .flatMap(geojson -> zones.estPolygoneValide(geojson)
                        .onErrorMap(DataAccessException.class,
                                e -> RefusExplique.demandeInvalide("Géométrie GeoJSON illisible"))
                        .flatMap(valide -> Boolean.TRUE.equals(valide)
                                ? Mono.just(geojson)
                                : Mono.error(RefusExplique.demandeInvalide(
                                        "Géométrie invalide : un polygone valide est attendu"))));
    }

    /** POLYGONE par défaut ; UNITES si demandé explicitement. */
    private static String typeDefinition(String demande) {
        return DEF_UNITES.equalsIgnoreCase(demande == null ? "" : demande.trim())
                ? DEF_UNITES : DEF_POLYGONE;
    }

    /**
     * Le GeoJSON de la zone selon son mode : en UNITES, l'union des contours des
     * unités choisies (validées : non vides, toutes du pays) ; en POLYGONE, la
     * géométrie fournie. Un mode UNITES sans union exploitable est refusé (400).
     */
    private Mono<String> geojsonPour(ZoneRequest req, String code, String typeDef) {
        if (DEF_UNITES.equals(typeDef)) {
            List<String> ids = req.uniteIds() == null ? List.of()
                    : req.uniteIds().stream().filter(s -> s != null && !s.isBlank()).distinct().toList();
            if (ids.isEmpty()) {
                return Mono.error(RefusExplique.demandeInvalide("Sélectionnez au moins une unité"));
            }
            return unitesRepo.compterDansPays(ids, code)
                    .flatMap(n -> n.intValue() == ids.size()
                            ? unitesRepo.unionDe(ids)
                            : Mono.error(RefusExplique.demandeInvalide(
                                    "Une unité sélectionnée est inconnue ou d'un autre pays")))
                    .flatMap(geojson -> geojson.isBlank()
                            ? Mono.error(RefusExplique.demandeInvalide("Union des unités vide"))
                            : Mono.just(geojson));
        }
        if (req.geojson() == null) {
            return Mono.error(RefusExplique.demandeInvalide("La géométrie GeoJSON est requise"));
        }
        return Mono.just(geometrieEnTexte(req.geojson()));
    }

    /** Mémorise les unités d'une zone UNITES (pour la ré-afficher/ré-éditer). */
    private Mono<Void> insererUnites(String zoneId, ZoneRequest req, String typeDef) {
        if (!DEF_UNITES.equals(typeDef) || req.uniteIds() == null) {
            return Mono.empty();
        }
        List<String> ids = req.uniteIds().stream()
                .filter(s -> s != null && !s.isBlank()).distinct().toList();
        return Flux.fromIterable(ids)
                .concatMap(uniteId -> zones.insererZoneUnite(zoneId, uniteId))
                .then();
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

    /**
     * Une zone + sa grille de paliers (vide hors mode PALIERS) + ses unités (vide
     * hors mode UNITES). On ne requête chaque détail que s'il est pertinent.
     */
    private Mono<ZoneResponse> versReponseAvecPaliers(ZoneGeoRepository.ZoneBrute b) {
        Mono<List<PalierResponse>> paliersM = (ModeTarif.depuis(b.mode()) != ModeTarif.PALIERS)
                ? Mono.just(List.of())
                : zones.paliersDe(b.id())
                        .map(p -> new PalierResponse(p.distMinKm(), p.distMaxKm(), p.frais()))
                        .collectList();
        Mono<List<ZoneResponse.UniteZone>> unitesM = !DEF_UNITES.equals(b.typeDefinition())
                ? Mono.just(List.of())
                : zones.unitesDe(b.id())
                        .map(u -> new ZoneResponse.UniteZone(u.id(), u.nom()))
                        .collectList();
        return Mono.zip(paliersM, unitesM).map(t -> versReponse(b, t.getT1(), t.getT2()));
    }

    private ZoneResponse versReponse(ZoneGeoRepository.ZoneBrute b, List<PalierResponse> paliers,
                                     List<ZoneResponse.UniteZone> unites) {
        return new ZoneResponse(b.id(), b.paysCode(), b.nom(),
                lireJson(b.geojson()), b.frais(), b.devise(), b.actif(),
                b.mode(), b.prixKm(), b.fraisMin(), b.fraisMax(), paliers,
                b.typeDefinition(), unites);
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
