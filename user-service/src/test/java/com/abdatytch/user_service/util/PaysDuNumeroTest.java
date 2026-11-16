package com.abdatytch.user_service.util;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le pays deduit d'un numero.
 *
 * <h2>Ce que ce test protege</h2>
 *
 * Ce seul champ debloque le passage en caisse : order-service lit
 * {@code user_profiles.country} pour figer le pays d'une commande et refuse de
 * deviner. Sans lui, {@code POST /orders/commandes} rendait 503 pour tout
 * compte neuf — au DERNIER clic du parcours d'achat, apres la saisie de
 * l'adresse de livraison.
 *
 * <p>Une deduction fausse est pire qu'absente : elle ferait des Senegalais des
 * Maliens, et market-service leur montrerait le mauvais catalogue sans que rien
 * n'echoue.
 */
@DisplayName("Le pays deduit de l'indicatif")
class PaysDuNumeroTest {

    @ParameterizedTest
    @CsvSource({
            "+22370000001, ML",
            "+221771234567, SN",
            "+2250701020304, CI",
            "+22670000000, BF",
            "+22790000000, NE",
            "+224620000000, GN",
            "+22220000000, MR",
            "+22890000000, TG",
            "+22990000000, BJ",
            "+233200000000, GH",
            "+2348012345678, NG",
            "+212600000000, MA",
            "+33612345678, FR",
            "+14155552671, US",
    })
    @DisplayName("chaque indicatif couvert donne son pays")
    void indicatifsCouverts(String numero, String attendu) {
        assertThat(PaysDuNumero.deduire(numero))
                .withFailMessage("""
                        %s n'a pas donne %s.

                        order-service refuse toute commande sans pays : une \
                        deduction manquante rend un compte incapable de \
                        commander, et le refus arrive au dernier clic du \
                        parcours d'achat.""", numero, attendu)
                .isEqualTo(attendu);
    }

    @Nested
    @DisplayName("Le piege de l'indicatif court")
    class IndicatifCourt {

        /**
         * LA PREMIERE VERSION DE CE TEST NE VERIFIAIT RIEN.
         *
         * <p>Elle eprouvait des numeros reels — « +22370000001 », « +234… » —
         * en affirmant que « 1 » est un prefixe de « 212 » et « 223 ». C'est
         * FAUX : « 212 » ne commence pas par « 1 ». Aucun numero de la table
         * reelle ne correspond a deux indicatifs, et le test passait donc
         * meme avec {@code findFirst()}.
         *
         * <p>Verifie par mutation : remplacer la selection par longueur par
         * {@code findFirst()} ne le faisait pas tomber. Il mesurait l'ordre
         * d'insertion de la {@code LinkedHashMap}, pas la regle.
         *
         * <p>La regle compte vraiment des qu'un indicatif du plan
         * nord-americain est ajoute — « 1242 » pour les Bahamas. Le test
         * l'eprouve donc sur une table qui contient ce couple, par la couture
         * {@code deduire(numero, table)} qui existe pour cela.
         */
        @Test
        @DisplayName("sur une table ambigue, le plus long indicatif l'emporte")
        void leLongLemporte() {
            // L'ordre d'insertion met volontairement le plus COURT d'abord :
            // c'est l'ordre qui piege findFirst().
            Map<String, String> ambigue = new LinkedHashMap<>();
            ambigue.put("1", "US");
            ambigue.put("1242", "BS");
            ambigue.put("1809", "DO");

            assertThat(PaysDuNumero.deduire("+12425551234", ambigue))
                    .withFailMessage("""
                            « +1242… » a ete attribue aux Etats-Unis.

                            Il correspond a « 1 » ET a « 1242 ». Une \
                            correspondance qui prend la PREMIERE trouvee depend \
                            de l'ordre de parcours de la table — qui n'est meme \
                            pas stable avec une HashMap. Les indicatifs doivent \
                            etre essayes du PLUS LONG au plus court.""")
                    .isEqualTo("BS");

            assertThat(PaysDuNumero.deduire("+18095551234", ambigue)).isEqualTo("DO");
            // Et un numero qui ne correspond QU'au court reste au court.
            assertThat(PaysDuNumero.deduire("+14155552671", ambigue)).isEqualTo("US");
        }

        @Test
        @DisplayName("un numero des Etats-Unis reste americain")
        void etatsUnis() {
            assertThat(PaysDuNumero.deduire("+14155552671")).isEqualTo("US");
        }
    }

    @Nested
    @DisplayName("Ce qui ne se devine pas")
    class Inconnu {

        /**
         * Un indicatif non couvert rend {@code null}, et NON une valeur par
         * defaut.
         *
         * <p>Un defaut « ML » ferait des Senegalais des Maliens en silence.
         * {@code null} est la verite — le pays reste a renseigner — et c'est
         * quelque chose que l'ecran peut dire.
         */
        @ParameterizedTest
        @ValueSource(strings = {"+81312345678", "+61400000000", "+998901234567"})
        @DisplayName("un indicatif non couvert rend null, pas un pays par defaut")
        void indicatifInconnu(String numero) {
            assertThat(PaysDuNumero.deduire(numero))
                    .withFailMessage("""
                            %s a recu un pays. Un indicatif non couvert doit \
                            rendre null : un defaut attribuerait un pays faux \
                            en silence, et market-service montrerait le mauvais \
                            catalogue sans que rien n'echoue.""", numero)
                    .isNull();
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "abc", "+", "++"})
        @DisplayName("une entree sans chiffre rend null sans lever")
        void entreeAbsurde(String numero) {
            assertThat(PaysDuNumero.deduire(numero)).isNull();
        }
    }

    @Test
    @DisplayName("espaces et tirets ne changent rien")
    void formatsTolerants() {
        // Le numero arrive normalement en E.164, mais un appelant interne
        // pourrait y laisser une mise en forme. La deduction ne doit pas en
        // dependre : le pays serait alors nul sans raison visible.
        assertThat(PaysDuNumero.deduire("+223 70 00 00 01")).isEqualTo("ML");
        assertThat(PaysDuNumero.deduire("223-70000001")).isEqualTo("ML");
    }
}
