package com.abdatytch.market_service.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La liste et le COMPTE du catalogue portent les MEMES criteres.
 *
 * <h2>Le defaut que ce garde-fou ferme</h2>
 *
 * R2DBC ne compose pas deux {@code @Query} : le {@code SELECT} et le
 * {@code COUNT} du catalogue doivent recopier leurs conditions. C'est la seule
 * duplication qui reste dans ce depot, et elle a DEJA divergé deux fois :
 *
 * <ul>
 *   <li>le COUNT ignorait le terme de recherche. Une recherche ramenant deux
 *       articles annoncait le total du catalogue entier, et l'ecran affichait
 *       quarante-neuf pages vides ;</li>
 *   <li>la variante « recherche » du SELECT ignorait la categorie. Choisir un
 *       rayon puis taper un mot rendait tout le catalogue, le rayon reste
 *       affiche a l'ecran comme s'il filtrait.</li>
 * </ul>
 *
 * <p>Les deux fois, le resultat etait un 200 avec le MAUVAIS ensemble — la
 * forme de defaut la plus difficile a voir, parce que rien n'echoue.
 *
 * <h2>Ce que ce test compare</h2>
 *
 * La clause {@code WHERE} des deux requetes, debarrassee de ce qui les
 * distingue legitimement : la projection ({@code p.*} contre {@code COUNT(*)})
 * et la pagination ({@code ORDER BY}/{@code LIMIT}/{@code OFFSET}, qui n'a
 * aucun sens sur un compte). Tout le reste doit etre identique, caractere pour
 * caractere apres normalisation des espaces.
 *
 * <p>Il lit le FICHIER SOURCE et non les annotations compilees, parce que
 * {@code PorteeDuCatalogue.CLAUSE_SQL} est concatenee a la compilation : lire
 * le source compare ce qu'un relecteur voit.
 */
@DisplayName("Le catalogue : liste et compte portent les memes criteres")
class CriteresDuCatalogueTest {

    private static final Path DEPOT = Path.of(
            "src/main/java/com/abdatytch/market_service/repository/ProduitRepository.java");

    @Test
    @DisplayName("la clause WHERE du SELECT et celle du COUNT sont identiques")
    void memesCriteres() throws IOException {
        String source = Files.readString(DEPOT);

        String liste = clauseDe(source, "catalogue");
        String compte = clauseDe(source, "compterLeCatalogue");

        assertThat(liste)
                .withFailMessage("""
                        La clause WHERE du SELECT du catalogue est introuvable.

                        Ce test ne protege plus rien : soit la methode a ete renommee, \
                        soit la requete ne s'ecrit plus par concatenation. Reparez le \
                        test AVANT de toucher la requete.""")
                .isNotEmpty();

        assertThat(compte)
                .withFailMessage("""
                        La clause WHERE du COUNT du catalogue est introuvable. \
                        Meme remarque.""")
                .isNotEmpty();

        assertThat(compte)
                .withFailMessage("""
                        Le SELECT et le COUNT du catalogue ne filtrent plus pareil.

                        SELECT : %s

                        COUNT  : %s

                        Un COUNT qui filtre MOINS annonce des pages vides ; un COUNT \
                        qui filtre PLUS cache la derniere page. Les deux rendent 200 \
                        avec le mauvais ensemble, et rien n'echoue.

                        R2DBC ne composant pas deux @Query, la duplication est \
                        inevitable : recopiez la ligne dans les DEUX requetes.""",
                        liste, compte)
                .isEqualTo(liste);
    }

    @Test
    @DisplayName("les trois criteres sont neutralisables, donc cumulables")
    void troisCriteresOptionnels() throws IOException {
        String clause = clauseDe(Files.readString(DEPOT), "catalogue");

        // Chaque critere doit etre garde par un « IS NULL OR » : c'est ce qui
        // le rend neutralisable INDEPENDAMMENT des deux autres. Sans cela il
        // faudrait une requete par combinaison — et c'est en ecrivant la
        // deuxieme que la categorie avait ete oubliee.
        assertThat(clause)
                .withFailMessage("""
                        Un critere du catalogue n'est plus neutralisable par NULL.

                        Clause actuelle : %s

                        Attendu : categorieId, vitrineId et motif, chacun garde par un \
                        « :x IS NULL OR ». Un critere qui ne se neutralise pas oblige \
                        a ecrire une requete par combinaison — et la deuxieme oublie \
                        toujours quelque chose.""", clause)
                .contains(":categorieId IS NULL OR")
                .contains(":vitrineId IS NULL OR")
                .contains(":motif IS NULL OR");
    }

    /**
     * Le {@code vitrineId} ne doit JAMAIS apparaitre en alternative.
     *
     * <p>Il vient de la requete HTTP. Pose en {@code OR} a cote de la clause de
     * visibilite, il deviendrait un contournement : demander la vitrine d'une
     * boutique suspendue rendrait ses articles. Pose en {@code AND}, il
     * restreint seulement.
     */
    @Test
    @DisplayName("le filtre de vitrine RESTREINT, il n'elargit pas")
    void vitrineEnIntersection() throws IOException {
        String source = Files.readString(DEPOT);

        for (String methode : List.of("catalogue", "compterLeCatalogue")) {
            String clause = clauseDe(source, methode);
            int position = clause.indexOf(":vitrineId");
            assertThat(position)
                    .withFailMessage("%s ne filtre plus par vitrine.", methode)
                    .isGreaterThan(0);

            // Entre la clause de visibilite et le critere de vitrine, il doit y
            // avoir un AND. Un OR ferait de l'identifiant d'URL une porte.
            String avant = clause.substring(0, position);
            assertThat(avant.substring(avant.lastIndexOf(')') + 1))
                    .withFailMessage("""
                            Dans %s, le filtre de vitrine n'est plus en intersection \
                            de la portee.

                            Ce qui precede « :vitrineId » : %s

                            Cet identifiant vient de l'URL, donc d'un inconnu. En OR, \
                            il contournerait la regle de visibilite et rendrait les \
                            articles d'une boutique suspendue ou jamais approuvee.""",
                            methode, avant)
                    .contains("AND");
        }
    }

    /**
     * Extrait la clause {@code WHERE} normalisee de la requete d'une methode.
     *
     * <h3>Deux versions de cette methode etaient fausses</h3>
     *
     * La premiere etait un seul motif non gourmand,
     * {@code @Query\((.*?)\)\s*Mono<...>\s+NOM\(}. En DOTALL, il demarre au
     * PREMIER {@code @Query} du fichier et traverse les suivants pour
     * atteindre la signature demandee : {@code clauseDe("compterLeCatalogue")}
     * rendait la clause du SELECT, et la comparaison etait vraie par
     * construction. Verifie par mutation : retirer le critere de categorie du
     * COUNT seul — le defaut historique exact — ne la faisait pas tomber.
     *
     * <p>La seconde decoupait bien par blocs mais prenait tout le texte avant
     * la signature, donc la PARENTHESE FERMANTE de l'annotation. Elle
     * disparaissait du SELECT, tronque a {@code ORDER BY}, et restait sur le
     * COUNT : les deux clauses differaient d'un caractere, toujours.
     *
     * <p>D'ou cette version : l'argument de l'annotation est delimite par
     * parentheses EQUILIBREES, en ignorant celles qui sont dans une chaine.
     * C'est une lecture de structure, pas de texte — et ce depot a deja paye
     * cinq garde-fous verts pour avoir confondu les deux.
     *
     * @return la clause, ou une chaine vide si la methode est introuvable
     */
    private static String clauseDe(String source, String methode) {
        Pattern signature = Pattern.compile(
                "(?:Flux|Mono)<[^>]+>\\s+" + Pattern.quote(methode) + "\\s*\\(");

        int curseur = 0;
        while (true) {
            int depart = source.indexOf("@Query(", curseur);
            if (depart < 0) {
                return "";
            }
            int ouvrante = depart + "@Query".length();
            int fermante = finDeLArgument(source, ouvrante);
            if (fermante < 0) {
                return "";
            }
            curseur = fermante + 1;

            // La signature doit suivre CETTE annotation, avant la prochaine.
            int prochaine = source.indexOf("@Query(", curseur);
            int borne = prochaine < 0 ? source.length() : prochaine;
            if (signature.matcher(source.substring(curseur, borne)).find()) {
                return normaliser(source.substring(ouvrante + 1, fermante));
            }
        }
    }

    /**
     * L'index de la parenthese qui ferme celle ouverte en {@code ouvrante}.
     *
     * <p>Les parentheses situees dans une chaine ne comptent pas : le SQL en
     * contient, et elles sont equilibrees ou non selon la requete.
     *
     * @return l'index, ou {@code -1} si l'annotation n'est pas fermee
     */
    private static int finDeLArgument(String source, int ouvrante) {
        int profondeur = 0;
        boolean dansUneChaine = false;
        for (int i = ouvrante; i < source.length(); i++) {
            char c = source.charAt(i);
            if (dansUneChaine) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    dansUneChaine = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> dansUneChaine = true;
                case '(' -> profondeur++;
                case ')' -> {
                    if (--profondeur == 0) {
                        return i;
                    }
                }
                default -> { }
            }
        }
        return -1;
    }

    /**
     * Recolle les morceaux concatenes et isole la clause {@code WHERE}.
     *
     * <p>La reference a {@code CLAUSE_SQL} est gardee sous un nom : elle est
     * identique des deux cotes par construction, et la comparer caractere pour
     * caractere ne dirait rien de plus. La pagination est retiree, parce
     * qu'elle distingue legitimement une liste d'un compte.
     */
    private static String normaliser(String requete) {
        String brut = requete
                .replace("+ PorteeDuCatalogue.CLAUSE_SQL", " <CLAUSE_PARTAGEE> ")
                .replaceAll("\"\\s*\\+\\s*\"", "")
                .replace("\"", "");

        int ou = brut.indexOf("WHERE");
        if (ou < 0) {
            return "";
        }
        String clause = brut.substring(ou + "WHERE".length());

        int fin = clause.indexOf("ORDER BY");
        if (fin >= 0) {
            clause = clause.substring(0, fin);
        }
        return clause.replaceAll("\\s+", " ").trim();
    }
}
