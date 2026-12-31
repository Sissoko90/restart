package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.ImportReferentielRequest;
import com.restart.geo_service.dto.response.UniteResponse;
import com.restart.geo_service.exception.RefusExplique;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.repository.UniteAdminRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.text.Normalizer;
import java.util.List;
import java.util.UUID;

/**
 * Import du référentiel administratif (régions/cercles/communes + contours) pour
 * un pays OUVERT, un niveau à la fois, depuis un FeatureCollection GeoJSON
 * (source geoBoundaries, licence CC-BY). Panafrican/data-driven : aucun pays ni
 * aucune unité codés en dur — l'admin fournit le fichier.
 *
 * <p>Chaque import d'un niveau est idempotent : on efface d'abord les unités de
 * ce (pays, position) puis on réinsère. Après insertion, {@code relierParents}
 * rattache chaque unité à son parent par CONTENANCE spatiale (indépendant du
 * nommage des propriétés). L'ordre d'import attendu est du plus large au plus
 * fin (position 1, puis 2, puis 3) pour que le parent existe au moment du lien.
 */
@Service
@RequiredArgsConstructor
public class ReferentielService {

    private final UniteAdminRepository unites;
    private final PaysRepository pays;
    private final ObjectMapper mapper;

    public Mono<Integer> importer(ImportReferentielRequest req) {
        String code = req.paysCode() == null ? "" : req.paysCode().trim().toUpperCase();
        int position = req.position() == null ? 0 : req.position();
        String champNom = (req.champNom() == null || req.champNom().isBlank())
                ? "shapeName" : req.champNom().trim();
        String source = (req.source() == null || req.source().isBlank())
                ? "geoBoundaries" : req.source().trim();

        if (position < 1) {
            return Mono.error(RefusExplique.demandeInvalide("La position du niveau doit être ≥ 1"));
        }
        JsonNode racine = req.featureCollection();
        JsonNode features = racine == null ? null : racine.get("features");
        if (features == null || !features.isArray() || features.isEmpty()) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Un FeatureCollection GeoJSON non vide est attendu (champ 'features')"));
        }

        return pays.findById(code)
                .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Pays inconnu")))
                .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                        ? Mono.just(p)
                        : Mono.error(RefusExplique.demandeInvalide("Ce pays n'est pas ouvert")))
                // Ré-import idempotent : on repart propre pour ce niveau.
                .then(unites.supprimerNiveau(code, position))
                .thenMany(Flux.fromIterable(features))
                .concatMap(f -> insererUne(f, code, position, champNom, source))
                // Un GeoJSON illisible fait lever ST_GeomFromGeoJSON (DataAccess) → 400.
                .onErrorMap(DataAccessException.class,
                        e -> RefusExplique.demandeInvalide("Géométrie GeoJSON illisible dans le fichier"))
                .reduce(0, (acc, n) -> acc + n.intValue())
                // Rattache les enfants à leur parent (sauf au niveau le plus large).
                .flatMap(total -> (position > 1
                        ? unites.relierParents(code, position).thenReturn(total)
                        : Mono.just(total)));
    }

    /**
     * Les unités d'un pays à une position, filtrées par parent pour la cascade.
     * {@code parentId} vide/nul ⇒ toutes les unités de cette position (niveau le
     * plus large). Jamais la géométrie.
     */
    public Mono<List<UniteResponse>> lister(String paysCode, int position, String parentId) {
        String code = paysCode == null ? "" : paysCode.trim().toUpperCase();
        String parent = (parentId == null || parentId.isBlank()) ? null : parentId;
        return unites.lister(code, position, parent)
                .map(u -> new UniteResponse(u.id(), u.paysCode(), u.position(), u.nom(), u.parentId()))
                .collectList();
    }

    /** Le contour simplifié d'une unité, en GeoJSON, pour l'aperçu carte. */
    public Mono<JsonNode> contour(String id) {
        return unites.contourSimplifie(id)
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Unité introuvable")))
                .map(mapper::readTree);
    }

    /** Une feature → une unité. Ignore une feature sans nom ou sans géométrie. */
    private Mono<Long> insererUne(JsonNode feature, String paysCode, int position,
                                  String champNom, String source) {
        JsonNode props = feature.get("properties");
        JsonNode geom = feature.get("geometry");
        if (props == null || geom == null || geom.isNull()) {
            return Mono.just(0L);
        }
        JsonNode nomNode = props.get(champNom);
        String nom = (nomNode == null || nomNode.isNull()) ? "" : nomNode.asString().trim();
        if (nom.isEmpty()) {
            return Mono.just(0L);
        }
        String geojson = mapper.writeValueAsString(geom);
        return unites.inserer(UUID.randomUUID().toString(), paysCode, position, nom,
                normaliser(nom), geojson, source);
    }

    /** Minuscule, sans accents ni espaces superflus — clé d'idempotence stable. */
    static String normaliser(String s) {
        String sansAccents = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return sansAccents.toLowerCase().trim().replaceAll("\\s+", " ");
    }
}
