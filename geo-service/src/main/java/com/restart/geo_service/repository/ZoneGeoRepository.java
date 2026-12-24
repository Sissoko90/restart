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
 * en texte GeoJSON (ST_AsGeoJSON) ; la résolution ne renvoie que des numériques.
 * Le pilote R2DBC n'a donc jamais à (dé)sérialiser un type binaire geometry, ce
 * qui garde l'accès non bloquant sans recourir à JDBC/boundedElastic.
 *
 * <h2>Tarification</h2>
 *
 * Chaque zone porte un {@code mode} (FORFAIT | PAR_KM | PALIERS) et les champs du
 * calcul par distance ({@code prix_km}, {@code frais_min}, {@code frais_max}) ;
 * les paliers vivent dans {@code zone_palier}. La distance boutique→client se
 * calcule en base avec {@code ST_Distance(::geography)} (en mètres, converti en
 * km), ce qui reste 100 % réactif.
 */
@Repository
@RequiredArgsConstructor
public class ZoneGeoRepository {

    private final DatabaseClient db;

    /** Une zone telle que lue (géométrie en GeoJSON texte, parsée par le service). */
    public record ZoneBrute(String id, String paysCode, String nom, String geojson,
                            BigDecimal frais, String devise, boolean actif,
                            String mode, BigDecimal prixKm, BigDecimal fraisMin, BigDecimal fraisMax,
                            String typeDefinition) {
    }

    /** Une unité liée à une zone « par unités » (pour ré-afficher la sélection). */
    public record UniteLien(String id, String nom) {
    }

    /** Un palier de distance (mode PALIERS). */
    public record PalierBrut(BigDecimal distMinKm, BigDecimal distMaxKm, BigDecimal frais) {
    }

    /**
     * Le nécessaire pour résoudre un frais : la zone qui contient le point, son
     * mode et ses paramètres de distance, plus la distance boutique→client
     * ({@code distKm}, nulle si aucune origine n'a été fournie).
     */
    public record ZoneTarif(String id, String nom, BigDecimal frais, String devise,
                            String mode, BigDecimal prixKm, BigDecimal fraisMin, BigDecimal fraisMax,
                            BigDecimal distKm) {
    }

    public Mono<Long> inserer(String id, String paysCode, String nom, String geojson,
                              BigDecimal frais, String devise, String mode,
                              BigDecimal prixKm, BigDecimal fraisMin, BigDecimal fraisMax,
                              String typeDefinition) {
        GenericExecuteSpec spec = db.sql("""
                        INSERT INTO zone (id, pays_code, nom, geom, frais_livraison, devise, actif,
                                          mode, prix_km, frais_min, frais_max, type_definition, created_at)
                        VALUES (:id, :pays, :nom,
                                ST_Multi(ST_SetSRID(ST_GeomFromGeoJSON(:geojson), 4326)),
                                :frais, :devise, TRUE,
                                :mode, :prixKm, :fraisMin, :fraisMax, :typeDef, CURRENT_TIMESTAMP)
                        """)
                .bind("id", id)
                .bind("pays", paysCode)
                .bind("nom", nom)
                .bind("geojson", geojson)
                .bind("frais", frais)
                .bind("mode", mode)
                .bind("typeDef", typeDefinition);
        spec = (devise == null) ? spec.bindNull("devise", String.class) : spec.bind("devise", devise);
        spec = (prixKm == null) ? spec.bindNull("prixKm", BigDecimal.class) : spec.bind("prixKm", prixKm);
        spec = (fraisMin == null) ? spec.bindNull("fraisMin", BigDecimal.class) : spec.bind("fraisMin", fraisMin);
        spec = (fraisMax == null) ? spec.bindNull("fraisMax", BigDecimal.class) : spec.bind("fraisMax", fraisMax);
        return spec.fetch().rowsUpdated();
    }

    public Mono<Long> insererPalier(String id, String zoneId, BigDecimal distMinKm,
                                    BigDecimal distMaxKm, BigDecimal frais, int position) {
        GenericExecuteSpec spec = db.sql("""
                        INSERT INTO zone_palier (id, zone_id, dist_min_km, dist_max_km, frais, position)
                        VALUES (:id, :zone, :distMin, :distMax, :frais, :position)
                        """)
                .bind("id", id)
                .bind("zone", zoneId)
                .bind("distMin", distMinKm)
                .bind("frais", frais)
                .bind("position", position);
        spec = (distMaxKm == null)
                ? spec.bindNull("distMax", BigDecimal.class)
                : spec.bind("distMax", distMaxKm);
        return spec.fetch().rowsUpdated();
    }

    public Flux<PalierBrut> paliersDe(String zoneId) {
        return db.sql("""
                        SELECT dist_min_km, dist_max_km, frais
                        FROM zone_palier WHERE zone_id = :zone
                        ORDER BY position, dist_min_km
                        """)
                .bind("zone", zoneId)
                .map((row, meta) -> new PalierBrut(
                        row.get("dist_min_km", BigDecimal.class),
                        row.get("dist_max_km", BigDecimal.class),
                        row.get("frais", BigDecimal.class)))
                .all();
    }

    public Mono<ZoneBrute> parId(String id) {
        return db.sql("""
                        SELECT id, pays_code, nom, ST_AsGeoJSON(geom) AS geojson,
                               frais_livraison, devise, actif, mode, prix_km, frais_min, frais_max,
                               type_definition
                        FROM zone WHERE id = :id
                        """)
                .bind("id", id)
                .map(ZoneGeoRepository::versBrute)
                .one();
    }

    public Flux<ZoneBrute> lister(String paysCode) {
        GenericExecuteSpec spec = db.sql("""
                        SELECT id, pays_code, nom, ST_AsGeoJSON(geom) AS geojson,
                               frais_livraison, devise, actif, mode, prix_km, frais_min, frais_max,
                               type_definition
                        FROM zone
                        WHERE (:pays IS NULL OR pays_code = :pays)
                        ORDER BY nom
                        """);
        spec = (paysCode == null) ? spec.bindNull("pays", String.class) : spec.bind("pays", paysCode);
        return spec.map(ZoneGeoRepository::versBrute).all();
    }

    /** Mémorise qu'une zone « par unités » inclut telle unité (pour la ré-édition). */
    public Mono<Long> insererZoneUnite(String zoneId, String uniteId) {
        return db.sql("INSERT INTO zone_unite (zone_id, unite_id) VALUES (:zone, :unite)")
                .bind("zone", zoneId)
                .bind("unite", uniteId)
                .fetch().rowsUpdated();
    }

    /** Les unités (id + nom) composant une zone « par unités » ; vide sinon. */
    public Flux<UniteLien> unitesDe(String zoneId) {
        return db.sql("""
                        SELECT u.id, u.nom
                        FROM zone_unite zu JOIN unite_admin u ON u.id = zu.unite_id
                        WHERE zu.zone_id = :zone
                        ORDER BY u.nom
                        """)
                .bind("zone", zoneId)
                .map((row, meta) -> new UniteLien(row.get("id", String.class), row.get("nom", String.class)))
                .all();
    }

    public Mono<Long> supprimer(String id) {
        return db.sql("DELETE FROM zone WHERE id = :id").bind("id", id).fetch().rowsUpdated();
    }

    /**
     * Met à jour une zone EXISTANTE (même motif que {@link #inserer} : la
     * géométrie arrive en texte GeoJSON, jamais en binaire sur le fil). Les
     * paliers et les liens d'unités ne sont PAS touchés ici — le service les
     * remplace séparément ({@link #supprimerPaliers}/{@link #supprimerUnites}
     * puis ré-insertion) pour refléter la nouvelle définition. Rend le nombre de
     * lignes affectées (0 = zone absente).
     */
    public Mono<Long> modifier(String id, String paysCode, String nom, String geojson,
                               BigDecimal frais, String devise, String mode,
                               BigDecimal prixKm, BigDecimal fraisMin, BigDecimal fraisMax,
                               String typeDefinition) {
        GenericExecuteSpec spec = db.sql("""
                        UPDATE zone SET
                            pays_code = :pays,
                            nom = :nom,
                            geom = ST_Multi(ST_SetSRID(ST_GeomFromGeoJSON(:geojson), 4326)),
                            frais_livraison = :frais,
                            devise = :devise,
                            mode = :mode,
                            prix_km = :prixKm,
                            frais_min = :fraisMin,
                            frais_max = :fraisMax,
                            type_definition = :typeDef
                        WHERE id = :id
                        """)
                .bind("id", id)
                .bind("pays", paysCode)
                .bind("nom", nom)
                .bind("geojson", geojson)
                .bind("frais", frais)
                .bind("mode", mode)
                .bind("typeDef", typeDefinition);
        spec = (devise == null) ? spec.bindNull("devise", String.class) : spec.bind("devise", devise);
        spec = (prixKm == null) ? spec.bindNull("prixKm", BigDecimal.class) : spec.bind("prixKm", prixKm);
        spec = (fraisMin == null) ? spec.bindNull("fraisMin", BigDecimal.class) : spec.bind("fraisMin", fraisMin);
        spec = (fraisMax == null) ? spec.bindNull("fraisMax", BigDecimal.class) : spec.bind("fraisMax", fraisMax);
        return spec.fetch().rowsUpdated();
    }

    /** Supprime tous les paliers d'une zone (avant ré-insertion lors d'une édition). */
    public Mono<Long> supprimerPaliers(String zoneId) {
        return db.sql("DELETE FROM zone_palier WHERE zone_id = :zone")
                .bind("zone", zoneId).fetch().rowsUpdated();
    }

    /** Supprime tous les liens d'unités d'une zone (avant ré-insertion lors d'une édition). */
    public Mono<Long> supprimerUnites(String zoneId) {
        return db.sql("DELETE FROM zone_unite WHERE zone_id = :zone")
                .bind("zone", zoneId).fetch().rowsUpdated();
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
     * La zone active qui CONTIENT le point de livraison, la plus petite d'abord
     * (la plus spécifique l'emporte en cas de chevauchement), avec sa tarification
     * et la distance boutique→client en kilomètres.
     *
     * <p>{@code ST_MakePoint(x, y)} attend (longitude, latitude). La distance
     * utilise la cast {@code ::geography} (mètres sur l'ellipsoïde WGS84) divisée
     * par 1000. Quand l'origine n'est pas fournie ({@code originLng}/{@code
     * originLat} nuls), {@code distKm} est nul et le service retombe sur le forfait.
     */
    public Mono<ZoneTarif> resoudre(String paysCode, double lng, double lat,
                                    Double originLng, Double originLat) {
        GenericExecuteSpec spec = db.sql("""
                        SELECT id, nom, frais_livraison, devise, mode, prix_km, frais_min, frais_max,
                               CASE WHEN :originLng IS NULL OR :originLat IS NULL THEN NULL
                                    ELSE ST_Distance(
                                            ST_SetSRID(ST_MakePoint(:originLng, :originLat), 4326)::geography,
                                            ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography) / 1000.0
                               END AS dist_km
                        FROM zone
                        WHERE actif
                          AND pays_code = :pays
                          AND ST_Contains(geom, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326))
                        ORDER BY ST_Area(geom) ASC
                        LIMIT 1
                        """)
                .bind("pays", paysCode)
                .bind("lng", lng)
                .bind("lat", lat);
        spec = (originLng == null)
                ? spec.bindNull("originLng", Double.class)
                : spec.bind("originLng", originLng);
        spec = (originLat == null)
                ? spec.bindNull("originLat", Double.class)
                : spec.bind("originLat", originLat);
        return spec.map((row, meta) -> new ZoneTarif(
                        row.get("id", String.class),
                        row.get("nom", String.class),
                        row.get("frais_livraison", BigDecimal.class),
                        row.get("devise", String.class),
                        row.get("mode", String.class),
                        row.get("prix_km", BigDecimal.class),
                        row.get("frais_min", BigDecimal.class),
                        row.get("frais_max", BigDecimal.class),
                        row.get("dist_km", BigDecimal.class)))
                .one();
    }

    /**
     * Le frais du palier qui CONTIENT la distance (en km) pour une zone :
     * {@code dist_min_km <= d < dist_max_km} (borne haute nulle = tranche ouverte).
     * Vide si aucun palier ne couvre la distance.
     */
    public Mono<BigDecimal> fraisPalier(String zoneId, BigDecimal distKm) {
        return db.sql("""
                        SELECT frais FROM zone_palier
                        WHERE zone_id = :zone
                          AND :dist >= dist_min_km
                          AND (dist_max_km IS NULL OR :dist < dist_max_km)
                        ORDER BY dist_min_km DESC
                        LIMIT 1
                        """)
                .bind("zone", zoneId)
                .bind("dist", distKm)
                .map((row, meta) -> row.get("frais", BigDecimal.class))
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
                Boolean.TRUE.equals(row.get("actif", Boolean.class)),
                row.get("mode", String.class),
                row.get("prix_km", BigDecimal.class),
                row.get("frais_min", BigDecimal.class),
                row.get("frais_max", BigDecimal.class),
                row.get("type_definition", String.class));
    }
}
