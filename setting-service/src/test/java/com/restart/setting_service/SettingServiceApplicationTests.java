package com.restart.setting_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import com.restart.setting_service.repositories.AfficheRepository;
import com.restart.setting_service.repositories.BanniereRepository;
import com.restart.setting_service.repositories.EvenementRepository;
import com.restart.setting_service.repositories.HeroImageRepository;
import com.restart.setting_service.repositories.JourneeEvenementRepository;
import com.restart.setting_service.repositories.SystemSettingRepository;
import com.restart.setting_service.repositories.ThemeEvenementRepository;
import com.restart.setting_service.repositories.UserSettingRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Vérifie que le contexte Spring démarre sans infrastructure externe.
 * Voir src/test/resources/application-test.yml.
 */
@SpringBootTest
@ActiveProfiles("test")
class SettingServiceApplicationTests {

	// R2DBC est désactivé en test : les repositories sont remplacés par des mocks
	@MockitoBean private SystemSettingRepository systemSettingRepository;
	@MockitoBean private UserSettingRepository userSettingRepository;
	@MockitoBean private AfficheRepository afficheRepository;
	@MockitoBean private BanniereRepository banniereRepository;
	@MockitoBean private HeroImageRepository heroImageRepository;
	@MockitoBean private ThemeEvenementRepository themeEvenementRepository;
	@MockitoBean private EvenementRepository evenementRepository;
	@MockitoBean private JourneeEvenementRepository journeeEvenementRepository;

	@Test
	void contextLoads() {
	}

}
