package com.abdatytch.order_service.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La commission n'est JAMAIS rendue a l'acheteur.
 *
 * <h2>Le defaut que ce garde-fou ferme</h2>
 *
 * Six appels construisent une {@code CommandeResponse}, chacun avec un drapeau
 * {@code montrerLaCommission}. Cinq passaient {@code false} sur les chemins de
 * l'acheteur. Le sixieme — le PASSAGE EN CAISSE, donc le chemin acheteur le
 * plus evident — passait {@code true}.
 *
 * <p>Mesure sur le service en marche :
 *
 * <pre>
 *   POST /orders/commandes
 *   -> { "montantArticles": 15000, "commissionMontant": 750, ... }
 * </pre>
 *
 * 750 sur 15 000, soit le taux de Sankadi — 5 % — rendu lisible a l'acheteur
 * au moment precis ou il commande. Ce que Sankadi prend sur une vente est une
 * affaire entre Sankadi et la boutique, et la javadoc de
 * {@code CommandeResponse} le dit depuis le debut.
 *
 * <h2>Pourquoi un test de source</h2>
 *
 * La question est : « existe-t-il un chemin d'ACHETEUR qui passe
 * {@code true} ? ». Un test de comportement devrait simuler les six chemins —
 * donc savoir d'avance qu'ils sont six, ce qui est exactement l'hypothese qui a
 * echoue. Le septieme ajoute demain fera tomber ce test s'il se trompe.
 *
 * <h2>La regle, telle qu'elle est verifiee</h2>
 *
 * Les chemins de l'acheteur sont ceux dont la methode englobante prend une
 * {@code PorteeDeLAcheteur} SANS role de transition. Plutot que de les
 * enumerer, ce test prend le probleme par l'autre bout : il nomme les trois
 * seuls endroits autorises a passer {@code true}, et refuse tout autre.
 */
@DisplayName("La commission est masquee a l'acheteur")
class CommissionMasqueeTest {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/abdatytch/order_service/service/impl/CommandeServiceImpl.java");

    /**
     * Les lignes autorisees a demander l'affichage de la commission, par la
     * methode qui les contient.
     *
     * <ul>
     *   <li>{@code commandesDeLaBoutique} — la boutique a le droit de voir ce
     *       qui lui est du, c'est meme l'essentiel pour elle ;</li>
     *   <li>{@code parStatut} — la file d'administration ;</li>
     *   <li>{@code detail} et {@code transition} — conditionnels : ils calculent
     *       le drapeau depuis le role, et ne le posent pas en dur.</li>
     * </ul>
     */
    private static final List<String> METHODES_AUTORISEES = List.of(
            "commandesDeLaBoutique", "parStatut", "detail", "appliquerLaTransition");

    @Test
    @DisplayName("aucun chemin d'acheteur ne demande la commission")
    void aucunCheminAcheteurNeLaMontre() throws IOException {
        String source = Files.readString(SOURCE);

        /* Chaque appel qui passe un `true` LITTERAL en dernier argument. Un
         * drapeau calcule — `role != RoleDeTransition.ACHETEUR` — n'est pas
         * concerne : il ne peut pas se tromper sans que le role se trompe. */
        Matcher m = Pattern.compile(
                "(avecLignes|rendreDepuisLesReservees|rendre)\\s*\\([^;]*?,\\s*true\\s*\\)",
                Pattern.DOTALL).matcher(source);

        List<String> suspects = new ArrayList<>();
        int vus = 0;
        while (m.find()) {
            vus++;
            String methode = methodeContenant(source, m.start());
            if (!METHODES_AUTORISEES.contains(methode)) {
                suspects.add(methode + " (ligne " + ligneDe(source, m.start()) + ")");
            }
        }

        assertThat(vus)
                .withFailMessage("""
                        Aucun appel reconnu dans %s.

                        Le motif ne reconnait plus rien, et ce test ne protege donc \
                        plus personne. Reparez-le AVANT de toucher au code.""", SOURCE)
                .isGreaterThan(0);

        assertThat(suspects)
                .withFailMessage("""
                        Ces methodes demandent l'affichage de la commission alors \
                        qu'elles ne sont pas sur la liste des chemins autorises :

                        %s

                        Methodes autorisees : %s

                        Si ce chemin est celui d'une BOUTIQUE ou d'une \
                        ADMINISTRATION, ajoutez-le a METHODES_AUTORISEES en disant \
                        ce qui l'autorise. Si c'est un chemin d'ACHETEUR, passez \
                        `false` : ce que Sankadi prend sur une vente est une affaire \
                        entre Sankadi et la boutique.""", suspects, METHODES_AUTORISEES)
                .isEmpty();
    }

    /** Le nom de la methode qui contient cette position. */
    private static String methodeContenant(String source, int position) {
        Matcher m = Pattern.compile(
                "(?:public|private|protected)\\s+(?:static\\s+)?[\\w<>,\\s\\[\\]?]+\\s+(\\w+)\\s*\\(")
                .matcher(source.substring(0, position));
        String dernier = "<hors methode>";
        while (m.find()) {
            dernier = m.group(1);
        }
        return dernier;
    }

    private static int ligneDe(String source, int position) {
        return (int) source.substring(0, position).chars().filter(c -> c == '\n').count() + 1;
    }
}
