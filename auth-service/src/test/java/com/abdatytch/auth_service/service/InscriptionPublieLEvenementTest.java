package com.abdatytch.auth_service.service;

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
 * TOUT chemin d'inscription publie {@code UserCreatedEvent}.
 *
 * <h2>Le defaut que ce garde-fou ferme</h2>
 *
 * Il y a deux chemins d'inscription — telephone et courriel — et un seul
 * publiait l'evenement. Celui qui l'oubliait etait le chemin TELEPHONE, donc la
 * voie principale au Mali.
 *
 * <p>Consequence mesuree sur un compte reellement cree par l'API :
 *
 * <pre>
 *   GET /users/me
 *   -> 404 « Utilisateur introuvable avec authUserId: 6bfd22da-… »
 * </pre>
 *
 * <p>Et ce n'est pas qu'un ecran vide. user-service est le detenteur du PAYS de
 * la personne, que market-service lit pour sa portee de catalogue et
 * qu'order-service lit pour pouvoir creer une commande. Sans profil,
 * l'inscription aboutissait, la session s'ouvrait avec un jeton valide, et plus
 * rien de personnel ne fonctionnait ensuite.
 *
 * <h2>Pourquoi rien ne l'avait vu</h2>
 *
 * L'inscription rendait 200 avec un jeton signe : du point de vue de l'appelant,
 * elle avait reussi. Le defaut n'apparaissait qu'au premier appel qui lit le
 * profil, plus tard, dans un autre service — et ressemblait alors a une panne de
 * user-service.
 *
 * <p>Aucun test unitaire ne pouvait l'attraper non plus : chacun verifiait SON
 * chemin, et le chemin courriel etait correct. Le defaut n'etait visible qu'en
 * COMPARANT les deux.
 *
 * <h2>Pourquoi un test de source</h2>
 *
 * La question posee est structurelle : y a-t-il un chemin d'inscription qui ne
 * publie pas ? Elle se lit dans le source, et un test de comportement
 * demanderait de simuler chacun des deux parcours — donc de savoir d'avance
 * qu'ils sont deux, ce qui est exactement l'hypothese qui a echoue.
 *
 * <p>Un troisieme parcours ajoute demain fera tomber ce test s'il oublie.
 */
@DisplayName("Toute inscription publie UserCreatedEvent")
class InscriptionPublieLEvenementTest {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/abdatytch/auth_service/service/impl/AuthServiceImpl.java");

    /** Les methodes qui creent un compte, et qui doivent donc publier. */
    private static final Pattern VERIFICATION_D_INSCRIPTION = Pattern.compile(
            "public Mono<AuthResponse> (verify\\w*Register\\w*)\\(");

    @Test
    @DisplayName("chaque methode verify*Register* publie l'evenement de creation")
    void chaqueInscriptionPublie() throws IOException {
        String source = Files.readString(SOURCE);

        Matcher m = VERIFICATION_D_INSCRIPTION.matcher(source);
        List<String> trouvees = new ArrayList<>();
        List<String> muettes = new ArrayList<>();

        while (m.find()) {
            String nom = m.group(1);
            trouvees.add(nom);
            if (!sansCommentaires(corpsDe(source, m.end())).contains("publishUserCreatedEvent")) {
                muettes.add(nom);
            }
        }

        assertThat(trouvees)
                .withFailMessage("""
                        Aucune methode d'inscription reconnue dans %s.

                        Le motif ne reconnait plus rien, et ce test ne protege donc \
                        plus personne. Reparez-le AVANT de toucher au code.""", SOURCE)
                .hasSizeGreaterThanOrEqualTo(2);

        assertThat(muettes)
                .withFailMessage("""
                        Ces chemins d'inscription creent un compte SANS publier \
                        UserCreatedEvent :

                        %s

                        user-service ne creera donc aucun profil. L'inscription \
                        rendra 200 avec un jeton valide, et tout ce qui lit le profil \
                        echouera ensuite :

                          GET /users/me                   -> 404
                          portee du catalogue (le pays)   -> valeur par defaut
                          POST /orders/commandes          -> pays inconnu

                        Le defaut est invisible a l'inscription et ressemble, plus \
                        tard, a une panne de user-service.

                        Chemins vus : %s""", muettes, trouvees)
                .isEmpty();
    }

    /**
     * Retire les commentaires d'un morceau de source.
     *
     * <h3>Pourquoi, et comment ce test a ete faux une premiere fois</h3>
     *
     * La premiere version cherchait {@code publishUserCreatedEvent} dans le
     * corps BRUT. Or le correctif a laisse dans ce corps un commentaire
     * expliquant pourquoi l'appel est obligatoire — commentaire qui contient le
     * nom de la methode.
     *
     * <p>Verifie par mutation : retirer l'APPEL en gardant le commentaire ne
     * faisait pas tomber le test. Il lisait du texte, pas de la structure, et
     * un commentaire qui parle d'un appel passait pour l'appel.
     *
     * <p>C'est la troisieme fois que ce depot paie cette confusion. La regle :
     * un garde-fou qui lit du source retire d'abord ce qui n'est pas du code.
     */
    private static String sansCommentaires(String code) {
        return code
                .replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("//[^\n]*", " ");
    }

    /**
     * Le corps d'une methode, des accolades equilibrees.
     *
     * <p>Equilibrees et non « jusqu'a la prochaine ligne vide » ou « jusqu'au
     * prochain {@code public} » : ces methodes contiennent des lambdas, donc des
     * accolades imbriquees, et un decoupage approximatif lirait le corps de la
     * methode SUIVANTE. Le test passerait alors parce que sa voisine publie.
     *
     * @param apres index juste apres la parenthese ouvrante de la signature
     */
    private static String corpsDe(String source, int apres) {
        int ouvrante = source.indexOf('{', apres);
        if (ouvrante < 0) {
            return "";
        }
        int profondeur = 0;
        for (int i = ouvrante; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                profondeur++;
            } else if (c == '}') {
                if (--profondeur == 0) {
                    return source.substring(ouvrante, i + 1);
                }
            }
        }
        return source.substring(ouvrante);
    }
}
