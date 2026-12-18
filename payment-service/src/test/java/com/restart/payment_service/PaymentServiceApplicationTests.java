package com.restart.payment_service;

import com.restart.payment_service.repository.PaymentProviderRepository;
import com.restart.payment_service.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Vérifie que le contexte Spring démarre sans infrastructure externe.
 * Voir src/test/resources/application-test.yml.
 */
@SpringBootTest
@ActiveProfiles("test")
class PaymentServiceApplicationTests {

	// R2DBC est désactivé en test : les repositories sont remplacés par des mocks
	@MockitoBean private PaymentProviderRepository paymentProviderRepository;
	@MockitoBean private PaymentRepository paymentRepository;

	@Test
	void contextLoads() {
	}

}
