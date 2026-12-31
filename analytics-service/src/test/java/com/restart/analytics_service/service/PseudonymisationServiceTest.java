package com.restart.analytics_service.service;

import com.restart.commons.security.HMACSignatureUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Le secret de pseudonymisation est tout ce qui protege l'identite du sujet.
 *
 * <h2>Ce que ces tests fixent (fail-closed)</h2>
 *
 * Le pseudonyme est un HMAC-SHA256 de l'identifiant sous ce secret. Un secret
 * vide, trop court, ou laisse a une valeur « a changer » rendrait les pseudonymes
 * rejouables par quiconque connait un identifiant (dictionnaire) — la
 * pseudonymisation serait pour de faux. On ne journalise plus un avertissement
 * (qu'un deploiement presse ignore) : le service REFUSE de demarrer. Ces tests
 * verifient que le constructeur leve bien l'exception plutot que de construire un
 * service qui pseudonymise sans proteger.
 */
class PseudonymisationServiceTest {

    private final HMACSignatureUtil hmac = new HMACSignatureUtil();

    @Test
    @DisplayName("secret vide : refus de demarrer")
    void secretVideRefuse() {
        assertThatThrownBy(() -> new PseudonymisationService(hmac, ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trop court");
    }

    @Test
    @DisplayName("secret null : refus de demarrer")
    void secretNullRefuse() {
        assertThatThrownBy(() -> new PseudonymisationService(hmac, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("secret trop court (< 16) : refus de demarrer")
    void secretTropCourtRefuse() {
        assertThatThrownBy(() -> new PseudonymisationService(hmac, "court"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("trop court");
    }

    @Test
    @DisplayName("secret marqueur de remplacement (meme assez long) : refus de demarrer")
    void secretMarqueurRefuse() {
        // 16+ caracteres, mais contient « changer » : c'est un placeholder, pas un secret.
        assertThatThrownBy(() -> new PseudonymisationService(hmac, "secret-a-changer-plus-tard"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("marqueur");
    }

    @Test
    @DisplayName("l'ancien defaut dev committe est desormais rejete (secret public)")
    void ancienDefautDevRejete() {
        // Cette valeur a ete committee un temps : elle est publique (historique git)
        // et ne doit plus jamais servir de secret.
        assertThatThrownBy(() -> new PseudonymisationService(hmac, "dev-analytics-pseudo-7b3c9f1e2a"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("marqueur");
    }

    @Test
    @DisplayName("secret solide : demarre et pseudonymise de maniere stable")
    void secretSolideDemarre() {
        PseudonymisationService service = new PseudonymisationService(hmac, "un-secret-local-robuste-32o-abc123");

        // Deterministe : meme entree -> meme pseudonyme (indispensable a erasure/export).
        String p1 = service.pseudonymiser("compte-42");
        String p2 = service.pseudonymiser("compte-42");
        assertThat(p1).isNotBlank().isEqualTo(p2);
        // Non reversible / non trivial : le pseudonyme n'est pas l'identifiant.
        assertThat(p1).isNotEqualTo("compte-42");
        // Identifiant absent -> pas de pseudonyme (evenement anonyme).
        assertThat(service.pseudonymiser(null)).isNull();
        assertThat(service.pseudonymiser("  ")).isNull();
    }

    @Test
    @DisplayName("le marqueur est detecte quelle que soit la casse")
    void marqueurInsensibleALaCasse() {
        Throwable t = catchThrowable(() -> new PseudonymisationService(hmac, "SECRET-PLACEHOLDER-XYZ"));
        assertThat(t).isInstanceOf(IllegalStateException.class);
    }
}
