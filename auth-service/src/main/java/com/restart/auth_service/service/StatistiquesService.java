package com.restart.auth_service.service;

import com.restart.auth_service.dto.response.StatistiquesUtilisateurs;
import com.restart.auth_service.dto.response.StatistiquesUtilisateurs.PointParJour;
import lombok.RequiredArgsConstructor;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agrège les chiffres du tableau de bord depuis la table {@code users}.
 *
 * <h2>Agrégation à la requête, et pas un magasin d'historique</h2>
 *
 * Les totaux et la courbe d'inscriptions sont calculés par {@code COUNT} et
 * {@code GROUP BY} sur la table elle-même, à chaque appel. Pas de table de
 * cumul à tenir à jour, pas de divergence possible entre un compteur et la
 * réalité : la source EST la table. Le jour où ces requêtes deviendront lentes
 * (grande volumétrie), un service d'analytics dédié pré-calculera des cumuls —
 * sans changer ce contrat.
 *
 * <h2>Pourquoi {@code DatabaseClient} et non un dépôt</h2>
 *
 * Une synthèse, c'est neuf {@code COUNT ... FILTER} en une seule passe sur la
 * table. Un dépôt R2DBC projetterait mal ce résultat hétérogène ;
 * {@code DatabaseClient} lit chaque colonne nommée telle quelle, sans deviner
 * un mapping.
 */
@Service
@RequiredArgsConstructor
public class StatistiquesService {

    private final DatabaseClient db;

    /**
     * La synthèse : neuf dénombrements en une passe. {@code FILTER (WHERE …)}
     * est la forme PostgreSQL d'un comptage conditionnel — un seul balayage de
     * la table plutôt qu'une requête par chiffre.
     */
    private static final String SYNTHESE = """
            SELECT
              COUNT(*)                                                             AS total,
              COUNT(*) FILTER (WHERE is_active)                                    AS actifs,
              COUNT(*) FILTER (WHERE NOT is_active)                                AS inactifs,
              COUNT(*) FILTER (WHERE is_locked)                                    AS verrouilles,
              COUNT(*) FILTER (WHERE is_email_verified)                            AS email_verifies,
              COUNT(*) FILTER (WHERE is_phone_verified)                            AS telephone_verifies,
              COUNT(*) FILTER (WHERE totp_enabled OR twofa_sms_enabled OR twofa_email_enabled) AS avec_2fa,
              COUNT(*) FILTER (WHERE created_at >= :depuis)                        AS nouveaux,
              COUNT(*) FILTER (WHERE last_login >= :depuis)                        AS actifs_recents
            FROM users
            """;

    /*
     * Comptes par rôle — TOUS les rôles réellement portés, pas seulement le rôle
     * principal. Un compte cumule un rôle principal (colonne {@code users.role},
     * « USER » par défaut) ET des rôles affectés ({@code user_role_assignments} :
     * MERCHANT, ADMIN, transporteur…). Ne grouper que sur {@code users.role} ne
     * montrait donc que « USER » et « SUPER_ADMIN » et masquait tous les autres.
     *
     * On UNIT donc les deux sources en paires DISTINCTES (compte, rôle) — l'UNION
     * (et non UNION ALL) déduplique le cas où le même rôle est à la fois principal
     * et affecté — puis on compte par rôle. Un compte est ainsi compté une fois
     * par rôle distinct qu'il détient réellement. Seuls les rôles affectés ACTIFS
     * entrent (une affectation révoquée ne compte plus).
     */
    private static final String PAR_ROLE = """
            SELECT role, COUNT(*) AS n FROM (
                SELECT id AS user_id, role FROM users
                UNION
                SELECT user_id, role FROM user_role_assignments WHERE is_active = TRUE
            ) roles_par_compte
            GROUP BY role
            ORDER BY n DESC
            """;

    /** Un point par jour : {@code date_trunc} ramène l'horodatage au jour. */
    private static final String PAR_JOUR = """
            SELECT CAST(date_trunc('day', created_at) AS date) AS jour, COUNT(*) AS n
            FROM users
            WHERE created_at >= :depuis
            GROUP BY 1
            ORDER BY 1
            """;

    public Mono<StatistiquesUtilisateurs> utilisateurs(int fenetreJours) {
        LocalDateTime depuis = LocalDateTime.now().minusDays(fenetreJours);

        Mono<long[]> synthese = db.sql(SYNTHESE)
                .bind("depuis", depuis)
                .map((row, meta) -> new long[] {
                        nombre(row.get("total", Long.class)),
                        nombre(row.get("actifs", Long.class)),
                        nombre(row.get("inactifs", Long.class)),
                        nombre(row.get("verrouilles", Long.class)),
                        nombre(row.get("email_verifies", Long.class)),
                        nombre(row.get("telephone_verifies", Long.class)),
                        nombre(row.get("avec_2fa", Long.class)),
                        nombre(row.get("nouveaux", Long.class)),
                        nombre(row.get("actifs_recents", Long.class)),
                })
                .one();

        Mono<Map<String, Long>> parRole = db.sql(PAR_ROLE)
                .map((row, meta) -> Map.entry(
                        String.valueOf(row.get("role", String.class)),
                        nombre(row.get("n", Long.class))))
                .all()
                // LinkedHashMap pour garder l'ordre décroissant de la requête.
                .collectMap(Map.Entry::getKey, Map.Entry::getValue, LinkedHashMap::new);

        Mono<List<PointParJour>> parJour = db.sql(PAR_JOUR)
                .bind("depuis", depuis)
                .map((row, meta) -> new PointParJour(
                        row.get("jour", LocalDate.class),
                        nombre(row.get("n", Long.class))))
                .all()
                .collectList();

        return Mono.zip(synthese, parRole, parJour).map(t -> {
            long[] s = t.getT1();
            return new StatistiquesUtilisateurs(
                    s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7], s[8],
                    fenetreJours, t.getT2(), t.getT3());
        });
    }

    /** Un {@code COUNT} ne rend jamais {@code null}, mais on ne le parie pas. */
    private static long nombre(Long valeur) {
        return valeur == null ? 0L : valeur;
    }
}
