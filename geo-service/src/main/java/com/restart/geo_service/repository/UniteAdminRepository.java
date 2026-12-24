package com.restart.geo_service.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Accès au référentiel des unités administratives (régions, cercles, communes...)
 * et à leurs contours. Même choix que {@link ZoneGeoRepository} : la GÉOMÉTRIE NE
 * TRAVERSE JAMAIS LE FIL R2DBC — on l'écrit depuis du GeoJSON texte
 * (ST_GeomFromGeoJSON) et on ne relit que du GeoJSON texte (ST_AsGeoJSON) ou des
 * numériques. L'accès reste donc non bloquant sans JDBC/boundedElastic.
 */
@Repository
@RequiredArgsConstructor
public class UniteAdminRepository {

    private final DatabaseClient db;

    /** Une unité, sans sa géométrie (trop lourde pour un listing de picker). */
    public record UniteBrute(String id, String paysCode, int position, String nom, String parentId) {
    }

    /** Efface toutes les unités d'un niveau d'un pays (ré-import idempotent). */
    public Mono<Long> supprimerNiveau(String paysCode, int position) {
        return db.sql("DELETE FROM unite_admin WHERE pays_code = :pays AND position = :position")
                .bind("pays", paysCode)
                .bind("position", position)
                .fetch().rowsUpdated();
    }

    /**
     * Insère une unité depuis du GeoJSON (géométrie Polygon/MultiPolygon WGS84).
     * {@code parent_id} reste nul ici ; il est résolu après coup par
     * {@link #relierParents} (contenance spatiale).
     */
    public Mono<Long> inserer(String id, String paysCode, int position, String nom,
                              String nomNormalise, String geojson, String source) {
        return db.sql("""
                        INSERT INTO unite_admin (id, pays_code, position, nom, nom_normalise,
                                                 source, geom, created_at)
                        VALUES (:id, :pays, :position, :nom, :nomNorm, :source,
                                ST_Multi(ST_SetSRID(ST_GeomFromGeoJSON(:geojson), 4326)),
                                CURRENT_TIMESTAMP)
                        """)
                .bind("id", id)
                .bind("pays", paysCode)
                .bind("position", position)
                .bind("nom", nom)
                .bind("nomNorm", nomNormalise)
                .bind("source", source == null ? "" : source)
                .bind("geojson", geojson)
                .fetch().rowsUpdated();
    }

    /**
     * Rattache chaque unité d'un niveau à son parent (position-1) par CONTENANCE
     * spatiale : le parent est l'unité de position-1 qui contient un point
     * intérieur de l'enfant ({@code ST_PointOnSurface}, garanti dans le polygone).
     * Ne dépend d'aucun nommage de propriété. À appeler après l'import du niveau
     * parent ET de l'enfant.
     */
    public Mono<Long> relierParents(String paysCode, int position) {
        return db.sql("""
                        UPDATE unite_admin c
                        SET parent_id = (
                            SELECT p.id FROM unite_admin p
                            WHERE p.pays_code = c.pays_code
                              AND p.position = c.position - 1
                              AND ST_Contains(p.geom, ST_PointOnSurface(c.geom))
                            LIMIT 1
                        )
                        WHERE c.pays_code = :pays AND c.position = :position
                        """)
                .bind("pays", paysCode)
                .bind("position", position)
                .fetch().rowsUpdated();
    }

    /**
     * Les unités d'un pays à une position donnée. Si {@code parentId} est fourni,
     * on ne garde que les enfants de ce parent (cascade Région→Cercle→Commune).
     * La géométrie n'est jamais renvoyée ici.
     */
    public Flux<UniteBrute> lister(String paysCode, int position, String parentId) {
        GenericExecuteSpec spec = db.sql("""
                        SELECT id, pays_code, position, nom, parent_id
                        FROM unite_admin
                        WHERE pays_code = :pays
                          AND position = :position
                          AND (:parentId IS NULL OR parent_id = :parentId)
                        ORDER BY nom
                        """)
                .bind("pays", paysCode)
                .bind("position", position);
        spec = (parentId == null)
                ? spec.bindNull("parentId", String.class)
                : spec.bind("parentId", parentId);
        return spec.map((row, meta) -> new UniteBrute(
                        row.get("id", String.class),
                        row.get("pays_code", String.class),
                        row.get("position", Integer.class),
                        row.get("nom", String.class),
                        row.get("parent_id", String.class)))
                .all();
    }

    /** Contour SIMPLIFIÉ en GeoJSON, pour l'aperçu carte (allège le transfert). */
    public Mono<String> contourSimplifie(String id) {
        return db.sql("""
                        SELECT ST_AsGeoJSON(ST_SimplifyPreserveTopology(geom, 0.001)) AS geojson
                        FROM unite_admin WHERE id = :id
                        """)
                .bind("id", id)
                .map((row, meta) -> row.get("geojson", String.class))
                .one();
    }

    /**
     * Combien, parmi {@code ids}, appartiennent au pays — pour valider une
     * sélection avant d'en faire l'union (refuser un id étranger/inconnu).
     */
    public Mono<Long> compterDansPays(List<String> ids, String paysCode) {
        return db.sql("""
                        SELECT COUNT(*) AS n FROM unite_admin
                        WHERE pays_code = :pays AND id IN (:ids)
                        """)
                .bind("pays", paysCode)
                .bind("ids", ids)
                .map((row, meta) -> row.get("n", Long.class))
                .one();
    }

    /**
     * L'UNION des contours des unités sélectionnées, en GeoJSON (MultiPolygon).
     * C'est la géométrie d'une zone définie « par unités » ; elle repart ensuite
     * dans {@code zone.geom} via le même chemin que les zones dessinées.
     */
    public Mono<String> unionDe(List<String> ids) {
        return db.sql("""
                        SELECT COALESCE(ST_AsGeoJSON(ST_Multi(ST_Union(geom))), '') AS geojson
                        FROM unite_admin WHERE id IN (:ids)
                        """)
                .bind("ids", ids)
                .map((row, meta) -> {
                    String s = row.get("geojson", String.class);
                    return s == null ? "" : s;
                })
                .one();
    }
}
