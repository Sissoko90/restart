package com.restart.gateway_service.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le caviardage des donnees sensibles dans les journaux de la passerelle.
 *
 * <h2>Ce que ce test protege</h2>
 *
 * {@link SecurityLogUtil} passe devant chaque ligne de log susceptible de
 * contenir un jeton Bearer, une cle d'API, un mot de passe, un email ou un
 * numero. Ce qui compte : que {@code sanitize} remplace reellement les motifs
 * (et NON qu'il recopie l'entree) et que les masqueurs ne laissent jamais voir
 * une valeur trop courte pour etre masquee en partie. Une entree nulle/vide doit
 * ressortir sans lever.
 */
@DisplayName("Le caviardage des journaux de la passerelle")
class SecurityLogUtilTest {

    @Nested
    @DisplayName("sanitize")
    class Sanitize {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(SecurityLogUtil.sanitize(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un jeton Bearer est remplace")
        void jetonBearer() {
            String masque = SecurityLogUtil.sanitize("Authorization: Bearer eyJhbG.ciOiJ.IUzI1NiJ9");
            assertThat(masque).contains("Bearer ***").doesNotContain("eyJhbG");
        }

        @Test
        @DisplayName("une cle d'API est remplacee par sa seule etiquette")
        void cleApi() {
            String masque = SecurityLogUtil.sanitize("api_key=ABCDEFGHIJ1234567890KL");
            assertThat(masque).contains("***").doesNotContain("ABCDEFGHIJ1234567890KL");
        }

        @Test
        @DisplayName("un mot de passe est remplace par sa seule etiquette")
        void motDePasse() {
            String masque = SecurityLogUtil.sanitize("password=SuperSecret1");
            assertThat(masque).contains("***").doesNotContain("SuperSecret1");
        }

        @Test
        @DisplayName("une chaine sans secret ressort inchangee")
        void sansSecret() {
            assertThat(SecurityLogUtil.sanitize("GET /api/v1/produits 200"))
                    .isEqualTo("GET /api/v1/produits 200");
        }
    }

    @Nested
    @DisplayName("maskEmail")
    class Email {

        @Test
        @DisplayName("null ressort tel quel")
        void nul() {
            assertThat(SecurityLogUtil.maskEmail(null)).isNull();
        }

        @Test
        @DisplayName("sans @ ressort tel quel")
        void sansArobase() {
            assertThat(SecurityLogUtil.maskEmail("pasdemail")).isEqualTo("pasdemail");
        }

        @Test
        @DisplayName("avec plusieurs @ ressort tel quel (format inattendu)")
        void deuxArobases() {
            assertThat(SecurityLogUtil.maskEmail("a@b@c")).isEqualTo("a@b@c");
        }

        @Test
        @DisplayName("une partie locale courte est entierement masquee")
        void localCourt() {
            assertThat(SecurityLogUtil.maskEmail("jo@example.com")).isEqualTo("**@example.com");
        }

        @Test
        @DisplayName("une partie locale longue garde la 1re et la derniere lettre")
        void localLong() {
            assertThat(SecurityLogUtil.maskEmail("john@example.com")).isEqualTo("j***n@example.com");
        }
    }

    @Nested
    @DisplayName("maskPhone")
    class Telephone {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"1234567"})
        @DisplayName("null, vide ou trop court ressort tel quel")
        void courtOuVide(String entree) {
            assertThat(SecurityLogUtil.maskPhone(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un numero assez long garde 3 chiffres de tete et 2 de queue")
        void assezLong() {
            assertThat(SecurityLogUtil.maskPhone("+33612345678")).isEqualTo("+33***78");
        }
    }

    @Nested
    @DisplayName("maskToken")
    class Jeton {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"court"})
        @DisplayName("null, vide ou court est entierement masque")
        void courtOuVide(String entree) {
            assertThat(SecurityLogUtil.maskToken(entree)).isEqualTo("***");
        }

        @Test
        @DisplayName("un jeton long garde 10 de tete et 5 de queue")
        void long_() {
            // "eyJhbGciOiJIUzI1NiJ9abcdef" = 26 caracteres (>= 20)
            assertThat(SecurityLogUtil.maskToken("eyJhbGciOiJIUzI1NiJ9abcdef"))
                    .isEqualTo("eyJhbGciOi***bcdef");
        }
    }

    @Nested
    @DisplayName("maskSecret")
    class Secret {

        @Test
        @DisplayName("null ressort null")
        void nul() {
            assertThat(SecurityLogUtil.maskSecret(null)).isNull();
        }

        @Test
        @DisplayName("un secret court est entierement masque")
        void court() {
            assertThat(SecurityLogUtil.maskSecret("court")).isEqualTo("***");
        }

        @Test
        @DisplayName("un secret long garde 4 de tete et 4 de queue")
        void long_() {
            assertThat(SecurityLogUtil.maskSecret("ABCDEFGHIJKLMNOP"))
                    .isEqualTo("ABCD***MNOP");
        }
    }

    @Nested
    @DisplayName("containsSensitiveData")
    class ContientDuSensible {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide : rien de sensible")
        void nullOuVide(String entree) {
            assertThat(SecurityLogUtil.containsSensitiveData(entree)).isFalse();
        }

        @Test
        @DisplayName("un jeton Bearer est detecte")
        void bearer() {
            assertThat(SecurityLogUtil.containsSensitiveData("Bearer eyJhbG.ciOiJ.IUzI1NiJ9")).isTrue();
        }

        @Test
        @DisplayName("un mot de passe est detecte")
        void motDePasse() {
            assertThat(SecurityLogUtil.containsSensitiveData("password=SuperSecret1")).isTrue();
        }

        @Test
        @DisplayName("une chaine anodine n'est pas detectee")
        void anodine() {
            assertThat(SecurityLogUtil.containsSensitiveData("GET /api/v1/produits 200")).isFalse();
        }
    }
}
