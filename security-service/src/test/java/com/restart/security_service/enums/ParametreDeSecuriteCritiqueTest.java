package com.restart.security_service.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La frontière CRITIQUE / courant : qui décide quoi.
 *
 * <p>Un paramètre critique n'est modifiable que par un SUPER_ADMIN ; le reste du
 * catalogue reste ouvert à l'ADMIN pour l'exploitation. Cette décision est lue
 * par le {@code @PreAuthorize} des endpoints de politique, donc elle doit être
 * exacte : classer un paramètre du mauvais côté ouvre une escalade (un ADMIN
 * retire une obligation de 2FA) ou bloque l'exploitation (un seuil de débit
 * passe au SUPER_ADMIN pour rien).
 */
@DisplayName("ParametreDeSecurite - la frontiere critique / courant")
class ParametreDeSecuriteCritiqueTest {

    @ParameterizedTest(name = "{0} est CRITIQUE")
    @ValueSource(strings = {
            "security.second-facteur-obligatoire-utilisateur",
            "security.second-facteur-obligatoire-admin",
            "security.max-login-attempts",
            "security.lockout-duration-minutes",
            "security.blocage-long-force-brute",
            "security.duree-blocage-long-minutes",
    })
    @DisplayName("obligations de 2FA et verrouillage : réservés au SUPER_ADMIN")
    void critiques(String cle) {
        assertThat(ParametreDeSecurite.estCritique(cle))
                .withFailMessage("%s doit être critique : sa modification retire une "
                        + "protection à toute la plateforme", cle)
                .isTrue();
    }

    @ParameterizedTest(name = "{0} reste à l'ADMIN")
    @ValueSource(strings = {
            "security.requetes-par-minute-par-ip",
            "security.duree-session-utilisateur-minutes",
            "security.duree-session-admin-minutes",
            "security.password-expiry-days",
            "security.export-libre-service",
            "security.complexite-mot-de-passe",
            "security.email-confirme-obligatoire",
    })
    @DisplayName("réglages d'exploitation : restent ouverts à l'ADMIN")
    void nonCritiques(String cle) {
        assertThat(ParametreDeSecurite.estCritique(cle))
                .withFailMessage("%s n'est pas critique : le passer au SUPER_ADMIN "
                        + "ferait de lui un passage obligé pour la routine", cle)
                .isFalse();
    }

    @Test
    @DisplayName("une clé INCONNUE n'est pas critique (le service la refusera en 400)")
    void cleInconnue() {
        // Un GET/PUT sur une clé hors catalogue doit recevoir 400 (clé inconnue),
        // pas 403 : la garde d'escalade ne se prononce pas sur ce qui n'existe pas.
        assertThat(ParametreDeSecurite.estCritique("security.cle-qui-nexiste-pas")).isFalse();
        assertThat(ParametreDeSecurite.estCritique(null)).isFalse();
    }
}
