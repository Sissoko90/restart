package com.abdatytch.user_service.util;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Le pays d'un numero de telephone, depuis son indicatif.
 *
 * <h2>LE DEFAUT QUE CETTE CLASSE FERME</h2>
 *
 * {@code user_profiles.country} n'etait JAMAIS renseigne. La colonne existait,
 * {@code UserDetailDTO} la rendait, {@code PUT /users/me} savait l'ecrire — et
 * rien ne la posait a la creation du profil.
 *
 * <p>Consequence mesuree de bout en bout, sur un compte reellement cree par
 * l'API :
 *
 * <pre>
 *   POST /orders/commandes
 *   -> 503 « Votre pays n'a pas pu etre determine »
 * </pre>
 *
 * order-service lit {@code country} pour figer le pays sur la commande, et
 * refuse plutot que de deviner — a juste titre : une commande au pays faux
 * devrait etre annulee APRES avoir reserve du stock. Mais comme personne ne
 * posait ce pays, <b>aucun compte neuf ne pouvait commander</b>. Il fallait
 * ouvrir son profil et choisir son pays a la main, et rien ne le disait.
 *
 * <p>Rien n'echouait a l'inscription. Le defaut n'apparaissait qu'au dernier
 * clic du parcours d'achat, apres la saisie de l'adresse de livraison.
 *
 * <h2>POURQUOI DEDUIRE, ET NON METTRE UNE VALEUR PAR DEFAUT</h2>
 *
 * Un defaut « ML » ferait des Senegalais des Maliens, silencieusement, et
 * market-service leur montrerait le mauvais catalogue. L'indicatif, lui, n'est
 * pas une supposition : c'est une information que la personne a fournie, et que
 * auth-service a verifiee par un code SMS.
 *
 * <p>Un indicatif inconnu rend donc {@code null}, et le pays reste a renseigner
 * — ce qui est la verite, et ce que l'ecran peut dire.
 *
 * <h2>Pourquoi une table a la main</h2>
 *
 * libphonenumber ferait cela mieux, et c'est une dependance de plusieurs
 * mega-octets pour une question a quinze reponses. La table couvre les pays
 * ou la plateforme opere, plus ceux d'ou vient la diaspora ; elle est lue par
 * un seul appelant, et {@code PaysDuNumeroTest} verifie qu'elle reste
 * coherente.
 *
 * <h2>Du PLUS LONG au plus court, et pourquoi ca compte un jour</h2>
 *
 * Aucun numero ne correspond a DEUX indicatifs de la table actuelle : « 1 »
 * n'est le prefixe d'aucun autre. La selection par longueur ne change donc
 * rien aujourd'hui, et {@code findFirst()} donnerait le meme resultat — ce qui
 * a d'ailleurs rendu une premiere version de {@code PaysDuNumeroTest}
 * inoperante : elle croyait verifier cette regle et ne verifiait que l'ordre
 * d'insertion.
 *
 * <p>Elle compte des qu'un indicatif du plan nord-americain est ajoute :
 * « 1242 » pour les Bahamas, « 1809 » pour la Republique dominicaine. Un
 * numero « +1242… » correspond alors a « 1 » ET a « 1242 », et la premiere
 * correspondance trouvee depend de l'ordre de parcours — qui n'est meme pas
 * stable avec une {@code HashMap}. Le defaut se manifesterait en production et
 * pas en test.
 *
 * <p>La regle est donc posee maintenant, et {@link #deduire(String, Map)}
 * existe pour qu'un test puisse l'eprouver sur une table qui contient un tel
 * couple — sans attendre que la table reelle en acquiere un.
 */
public final class PaysDuNumero {

    /** Indicatif international vers code ISO 3166-1 alpha-2. */
    private static final Map<String, String> PAR_INDICATIF = new LinkedHashMap<>();

    static {
        // Afrique de l'Ouest, ou la plateforme opere.
        PAR_INDICATIF.put("223", "ML"); // Mali
        PAR_INDICATIF.put("221", "SN"); // Senegal
        PAR_INDICATIF.put("225", "CI"); // Cote d'Ivoire
        PAR_INDICATIF.put("226", "BF"); // Burkina Faso
        PAR_INDICATIF.put("227", "NE"); // Niger
        PAR_INDICATIF.put("224", "GN"); // Guinee
        PAR_INDICATIF.put("222", "MR"); // Mauritanie
        PAR_INDICATIF.put("228", "TG"); // Togo
        PAR_INDICATIF.put("229", "BJ"); // Benin
        PAR_INDICATIF.put("233", "GH"); // Ghana
        PAR_INDICATIF.put("234", "NG"); // Nigeria
        // Diaspora.
        PAR_INDICATIF.put("212", "MA"); // Maroc
        PAR_INDICATIF.put("33", "FR");  // France
        PAR_INDICATIF.put("1", "US");   // Etats-Unis et Canada
    }

    private PaysDuNumero() {
    }

    /**
     * Le code ISO du pays, ou {@code null} si l'indicatif est inconnu.
     *
     * @param numero un numero au format E.164, avec ou sans le {@code +}
     */
    public static String deduire(String numero) {
        return deduire(numero, PAR_INDICATIF);
    }

    /**
     * La meme deduction, sur une table fournie.
     *
     * <p>Visible pour le test, et uniquement pour lui. La regle « le plus long
     * l'emporte » ne se laisse pas eprouver sur la table reelle, qui ne
     * contient aucun couple ambigu : il faut une table ou « 1 » et « 1242 »
     * coexistent. Sans cette couture, le test passait avec
     * {@code findFirst()} — donc il ne verifiait rien.
     *
     * @param table indicatif vers code ISO
     */
    static String deduire(String numero, Map<String, String> table) {
        if (numero == null || numero.isBlank()) {
            return null;
        }

        // Ne garder que les chiffres : le numero peut arriver « +223… », et un
        // appelant pourrait un jour y laisser une espace ou un tiret.
        String chiffres = numero.replaceAll("\\D", "");
        if (chiffres.isEmpty()) {
            return null;
        }

        // DU PLUS LONG AU PLUS COURT, et non la premiere correspondance : voir
        // la javadoc de la classe pour le cas « 1 » contre « 1242 ».
        return table.entrySet().stream()
                .filter(entree -> chiffres.startsWith(entree.getKey()))
                .max(Map.Entry.comparingByKey(
                        (a, b) -> Integer.compare(a.length(), b.length())))
                .map(Map.Entry::getValue)
                .orElse(null);
    }
}
