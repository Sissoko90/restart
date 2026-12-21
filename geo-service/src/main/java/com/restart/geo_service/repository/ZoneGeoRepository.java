package com.restart.geo_service.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.core.DatabaseClient.GenericExecuteSpec;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;

/**
 * Accès aux zones PostGIS en R2DBC. Choix clé : la GÉOMÉTRIE NE TRAVERSE JAMAIS
 * LE FIL. On l'écrit depuis du texte GeoJSON (ST_GeomFromGeoJSON) et on la relit
 * en texte GeoJSON (ST_AsGeoJSON) ; la résolution ne renvoie qu'un numérique.
 * Le pilote R2DBC n'a donc jamais à (dé)sérialiser un type binaire geometry, ce
 * qui garde l'accès non bloquant sans recourir à JDBC/boundedElastic.
 */
@Repository
@RequiredArgsConstructor
public class ZoneGeoRepository {

    private final DatabaseClient db;

    /** Une zone telle que lue (géométrie en GeoJSON texte, parsée par le service). */
    public record ZoneBrute(String id, String paysCode, String nom, String geojson,
                            BigDecimal frais, String devise, boolean actif) {
    }

    /** Le strict nécessaire pour un frais de livraison résolu. */
    public record ZoneFrais(String id, String nom, BigDecimal frais, String devise) {
    }

    public Mono<Long> inserer(String id, String paysCode, String nom, String geojson,
                              BigDecimal frais, String devise) {
        GenericExecuteSpec spec = db.sql("""
                        INSERT INTO zone (id, pays_code, nom, geom, frais_livraison, devise, actif, created_at)
                        VALUES (:id, :pays, :nom,
                                ST_Multi(ST_SetSRID(ST_GeomFromGeoJSON(:geojson), 4326)),
                                :frais, :devise, TRUE, CURRENT_TIMESTAMP)
                        """)
                .bind("id", id)
                .bind("pays", paysCode)
                .bind("nom", nom)
                .bind("geojson", geojson)
                .bind("frais", frais);
        spec = (devise == null) ? spec.bindNull("devise", String.class) : spec.bind("devise", devise);
        return spec.fetch().rowsUpdated();
    }

    public Mono<ZoneBrute> parId(String id) {
        return db.sql("""
                        SELECT id, pays_code, nom, ST_AsGeoJSON(geom) AS geojson,
                               frais_livraison, devise, actif
                        FROM zone WHERE id = :id
                        """)
                .bind("id", id)
                .map(ZoneGeoRepository::versBrute)
                .one();
    }

    public Flux<ZoneBrute> lister(String paysCode) {
        GenericExecuteSpec spec = db.sql("""
                        SELECT id, pays_code, nom, ST_AsGeoJSON(geom) AS geojson,
                               frais_livraison, devise, actif
                        FROM zone
                        WHERE (:pays IS NULL OR pays_code = :pays)
                        ORDER BY nom
                        """);
        spec = (paysCode == null) ? spec.bindNull("pays", String.class) : spec.bind("pays", paysCode);
        return spec.map(ZoneGeoRepository::versBrute).all();
    }

    public Mono<Long> supprimer(String id) {
        return db.sql("DELETE FROM zone WHERE id = :id").bind("id", id).fetch().rowsUpdated();
    }

    /**
     * Valide la géométrie AVANT insertion : ST_GeomFromGeoJSON lèverait une
     * erreur sur un JSON illisible (→ 400 côté service), mais il accepte des
     * anneaux dégénérés (2 points, auto-intersection) sans broncher. On exige donc
     * un polygone topologiquement valide, sinon ST_Contains serait silencieusement
     * faux. {@code GeometryType} rend le type sans préfixe (POLYGON/MULTIPOLYGON).
     */
    public Mono<Boolean> estPolygoneValide(String geojson) {
        return db.sql("""
                        SELECT (ST_IsValid(g) AND GeometryType(g) IN ('POLYGON', 'MULTIPOLYGON')) AS ok
                        FROM (SELECT ST_SetSRID(ST_GeomFromGeoJSON(:geojson), 4326) AS g) t
                        """)
                .bind("geojson", geojson)
                .map((row, meta) -> Boolean.TRUE.equals(row.get("ok", Boolean.class)))
                .one();
    }

    /**
     * La zone active qui CONTIENT le point, la plus petite d'abord (la plus
     * spécifique l'emporte en cas de chevauchement). {@code ST_MakePoint(x, y)}
     * attend (longitude, latitude).
     */
    public Mono<ZoneFrais> resoudre(String paysCode, double longitude, double latitude) {
        return db.sql("""
                        SELECT id, nom, frais_livraison, devise
                        FROM zone
                        WHERE actif
                          AND pays_code = :pays
                          AND ST_Contains(geom, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326))
                        ORDER BY ST_Area(geom) ASC
                        LIMIT 1
                        """)
                .bind("pays", paysCode)
                .bind("lng", longitude)
                .bind("lat", latitude)
                .map((row, meta) -> new ZoneFrais(
                        row.get("id", String.class),
                        row.get("nom", String.class),
                        row.get("frais_livraison", BigDecimal.class),
                        row.get("devise", String.class)))
                .one();
    }

    private static ZoneBrute versBrute(io.r2dbc.spi.Row row, io.r2dbc.spi.RowMetadata meta) {
        return new ZoneBrute(
                row.get("id", String.class),
                row.get("pays_code", String.class),
                row.get("nom", String.class),
                row.get("geojson", String.class),
                row.get("frais_livraison", BigDecimal.class),
                row.get("devise", String.class),
                Boolean.TRUE.equals(row.get("actif", Boolean.class)));
    }
}
