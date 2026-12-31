package com.restart.user_service.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le masquage des donnees personnelles dans les journaux.
 *
 * <h2>Ce que ce test protege</h2>
 *
 * {@link PIIMaskingUtil} est la seule barriere entre une donnee sensible et le
 * journal : un email, un numero, un jeton ou un UUID qui traverse une ligne de
 * log doit en ressortir caviarde. Ce qui compte ici, ce sont les BORNES : la
 * valeur trop courte pour laisser voir un prefixe doit etre masquee ENTIEREMENT
 * (sinon le « masque » revele la donnee), et l'entree vide/nulle doit ressortir
 * telle quelle sans lever (une exception dans un masqueur ferait tomber la ligne
 * de log qu'il devait proteger).
 */
@DisplayName("Le masquage des donnees personnelles (PII)")
class PIIMaskingUtilTest {

    @Nested
    @DisplayName("Email")
    class Email {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskEmail(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un email invalide (sans @, ou @ en tete) est masque entierement")
        void invalide() {
            assertThat(PIIMaskingUtil.maskEmail("pasdemail")).isEqualTo("***");
            assertThat(PIIMaskingUtil.maskEmail("@example.com")).isEqualTo("***");
        }

        @Test
        @DisplayName("une partie locale trop courte ne laisse voir aucun prefixe")
        void localCourt() {
            assertThat(PIIMaskingUtil.maskEmail("jo@example.com")).isEqualTo("***@example.com");
            assertThat(PIIMaskingUtil.maskEmail("a@example.com")).isEqualTo("***@example.com");
        }

        @Test
        @DisplayName("une partie locale longue ne laisse voir que 2 caracteres")
        void localLong() {
            assertThat(PIIMaskingUtil.maskEmail("john.doe@example.com")).isEqualTo("jo***@example.com");
        }
    }

    @Nested
    @DisplayName("Numero de telephone")
    class Telephone {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskPhoneNumber(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un numero trop court est masque entierement")
        void tropCourt() {
            // longueur <= prefixe(3) + suffixe(2) = 5
            assertThat(PIIMaskingUtil.maskPhoneNumber("12345")).isEqualTo("***");
        }

        @Test
        @DisplayName("un numero assez long garde le code pays et les 2 derniers chiffres")
        void assezLong() {
            assertThat(PIIMaskingUtil.maskPhoneNumber("+33612345678")).isEqualTo("+33***78");
        }
    }

    @Nested
    @DisplayName("Nom")
    class Nom {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskName(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un nom d'une lettre est masque entierement")
        void uneLettre() {
            assertThat(PIIMaskingUtil.maskName("J")).isEqualTo("***");
        }

        @Test
        @DisplayName("un nom garde l'initiale puis le masque")
        void initiale() {
            assertThat(PIIMaskingUtil.maskName("John")).isEqualTo("J***");
        }
    }

    @Nested
    @DisplayName("Adresse")
    class Adresse {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskAddress(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("avec une ville, la rue longue est tronquee et la ville conservee")
        void avecVilleRueLongue() {
            assertThat(PIIMaskingUtil.maskAddress("123 Main Street, Paris"))
                    .isEqualTo("123 Main S***, Paris");
        }

        @Test
        @DisplayName("avec une ville, une rue courte reste entiere")
        void avecVilleRueCourte() {
            assertThat(PIIMaskingUtil.maskAddress("12 Rue, Bamako"))
                    .isEqualTo("12 Rue, Bamako");
        }

        @Test
        @DisplayName("sans virgule, une adresse longue est tronquee")
        void sansVirguleLongue() {
            assertThat(PIIMaskingUtil.maskAddress("123456789012345678"))
                    .isEqualTo("123456789012345***");
        }

        @Test
        @DisplayName("sans virgule, une adresse courte reste entiere")
        void sansVirguleCourte() {
            assertThat(PIIMaskingUtil.maskAddress("Petite rue")).isEqualTo("Petite rue");
        }
    }

    @Nested
    @DisplayName("UUID")
    class Uuid {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskUUID(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un UUID trop court est masque entierement")
        void tropCourt() {
            assertThat(PIIMaskingUtil.maskUUID("12345678")).isEqualTo("***");
        }

        @Test
        @DisplayName("un UUID garde ses 8 premiers caracteres")
        void gardePrefixe() {
            assertThat(PIIMaskingUtil.maskUUID("550e8400-e29b-41d4-a716-446655440000"))
                    .isEqualTo("550e8400-***");
        }
    }

    @Nested
    @DisplayName("Jeton")
    class Jeton {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskToken(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("un jeton trop court est masque entierement")
        void tropCourt() {
            assertThat(PIIMaskingUtil.maskToken("abcdefghij")).isEqualTo("***");
        }

        @Test
        @DisplayName("un jeton garde ses 10 premiers caracteres")
        void gardePrefixe() {
            assertThat(PIIMaskingUtil.maskToken("eyJhbGciOiJIUzI1NiJ9"))
                    .isEqualTo("eyJhbGciOi***");
        }
    }

    @Nested
    @DisplayName("Masquage complet")
    class MasquageComplet {

        @ParameterizedTest
        @NullAndEmptySource
        @DisplayName("null ou vide ressort tel quel")
        void nullOuVide(String entree) {
            assertThat(PIIMaskingUtil.maskCompletely(entree)).isEqualTo(entree);
        }

        @Test
        @DisplayName("une valeur presente est entierement masquee")
        void valeurPresente() {
            assertThat(PIIMaskingUtil.maskCompletely("secret")).isEqualTo("***");
        }
    }
}
