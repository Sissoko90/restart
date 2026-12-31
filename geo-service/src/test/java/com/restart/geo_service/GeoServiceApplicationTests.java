package com.restart.geo_service;

import com.restart.geo_service.repository.AdresseRepository;
import com.restart.geo_service.repository.PaysNiveauRepository;
import com.restart.geo_service.repository.PaysRepository;
import com.restart.geo_service.repository.UniteAdminRepository;
import com.restart.geo_service.repository.ZoneGeoRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Vérifie que le contexte Spring démarre sans config-server, sans .env et sans
 * base PostgreSQL/PostGIS vivante.
 *
 * <p>{@code @ActiveProfiles("test")} charge {@code application-test.yml}, qui
 * exclut les auto-configurations R2DBC et Flyway. R2DBC désactivé, les
 * repositories ne sont plus créés : on les remplace par des mocks, sinon les
 * services qui en dépendent ne se construisent pas et le contexte ne démarre
 * pas. Les deux dépôts concrets (ZoneGeoRepository, UniteAdminRepository)
 * injectent un {@code DatabaseClient} : les mocker évite aussi d'exiger ce bean.
 *
 * <p>Limite connue (voir mémoire projet) : R2DBC désactivé, une colonne
 * manquante reste invisible jusqu'au démarrage réel. Ce test prouve le câblage
 * du contexte, pas la justesse du schéma — à compléter par Testcontainers.
 */
@SpringBootTest
@ActiveProfiles("test")
class GeoServiceApplicationTests {

	@MockitoBean private AdresseRepository adresseRepository;
	@MockitoBean private PaysNiveauRepository paysNiveauRepository;
	@MockitoBean private PaysRepository paysRepository;
	@MockitoBean private UniteAdminRepository uniteAdminRepository;
	@MockitoBean private ZoneGeoRepository zoneGeoRepository;

	@Test
	void contextLoads() {
	}

}
