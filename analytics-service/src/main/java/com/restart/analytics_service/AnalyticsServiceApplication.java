package com.restart.analytics_service;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * analytics-service : ingestion d'evenements comportementaux (sous consentement),
 * faits d'achat (depuis order.paid), classements de popularite pre-calcules et
 * recommandation honnete (revalidee aupres de market).
 *
 * <p>{@code @EnableScheduling} arme le job d'agregation {@code CalculPopulariteJob} :
 * tout calcul vit HORS du chemin requete (voir [[politique-non-bloquante]]).
 */
@SpringBootApplication
@EnableScheduling
public class AnalyticsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnalyticsServiceApplication.class, args);
    }

}
