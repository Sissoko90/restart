package com.restart.auth_service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import com.restart.auth_service.repository.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Vérifie que le contexte Spring démarre sans config-server ni fichier .env.
 * Les valeurs factices sont dans src/test/resources/application-test.yml.
 */
@SpringBootTest
@ActiveProfiles("test")
class AuthServiceApplicationTests {

	// R2DBC est désactivé en test : les repositories sont remplacés par des mocks
	@MockitoBean private UserRepository userRepository;
	@MockitoBean private RoleRepository roleRepository;
	@MockitoBean private UserRoleAssignmentRepository userRoleAssignmentRepository;
	@MockitoBean private RefreshTokenRepository refreshTokenRepository;
	@MockitoBean private VerificationCodeRepository verificationCodeRepository;
	@MockitoBean private OAuthAccountRepository oAuthAccountRepository;
	// Clients OAuth2 machine (flux client_credentials) : requis par OAuth2TokenServiceImpl.
	@MockitoBean private OAuthClientRepository oAuthClientRepository;
	@MockitoBean private BiometricCredentialRepository biometricCredentialRepository;
	@MockitoBean private AuthenticationLogRepository authenticationLogRepository;
	@MockitoBean private AppareilDeConfianceRepository appareilDeConfianceRepository;
	@MockitoBean private CodeDeSecoursRepository codeDeSecoursRepository;

	// Registre des effacements RGPD (voir docs/COMPLIANCE.md §1). Comme les
	// autres, ces repositories sont mockés : ce test vérifie le câblage du
	// contexte, pas la persistance — celle-ci l'est par
	// AuthPersistenceIntegrationTest, sur un vrai PostgreSQL.
	@MockitoBean private ErasureRequestRepository erasureRequestRepository;
	@MockitoBean private ErasureAcknowledgementRepository erasureAcknowledgementRepository;

	// Export RGPD en libre-service (AccountExportService) : requetes + parties.
	// Memes raisons que ci-dessus — R2DBC desactive en test, on mocke les repos,
	// sinon AccountExportService ne se construit pas et le contexte ne demarre pas.
	@MockitoBean private ExportRequestRepository exportRequestRepository;
	@MockitoBean private ExportPartRepository exportPartRepository;

	// StatistiquesService lit les tableaux de bord admin via un DatabaseClient
	// R2DBC (et non un repository). R2DBC etant desactive en test, il n'y a
	// aucun DatabaseClient dans le contexte : on le mocke, sinon le service ne
	// peut pas se construire et le contexte ne demarre pas.
	@MockitoBean private org.springframework.r2dbc.core.DatabaseClient databaseClient;

	// AuthServiceImpl construit un TransactionalOperator a partir d'un
	// ReactiveTransactionManager (atomicite du login / changement de mot de passe,
	// durcissement anti-force-brute). Ce manager est fourni par l'auto-config
	// R2DBC, DESACTIVEE en test comme les repositories ci-dessus : sans mock, le
	// contexte ne demarre pas (« No qualifying bean of type
	// ReactiveTransactionManager »). On le mocke pour la meme raison que les repos
	// et le DatabaseClient — ce test verifie le cablage, pas une transaction reelle.
	@MockitoBean private org.springframework.transaction.ReactiveTransactionManager reactiveTransactionManager;

	@Test
	void contextLoads() {
	}

}
