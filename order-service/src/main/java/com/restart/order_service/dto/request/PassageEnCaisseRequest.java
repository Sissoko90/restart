package com.restart.order_service.dto.request;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Ou envoyer le colis.
 *
 * <h2>LE DEFAUT QUE CE DTO FERME</h2>
 *
 * {@code POST /orders/commandes} ne prenait AUCUN corps. Une commande naissait
 * donc sans adresse, et la boutique recevait les articles, les montants, et
 * aucun endroit ou livrer.
 *
 * <p>Rien n'echouait : 201 a la caisse, la machine a etats acceptait PREPAREE
 * puis EXPEDIEE. Un colis « expedie » vers nulle part. La place de marche ne
 * pouvait pas livrer, et aucun test, aucune sonde, aucune alerte ne pouvait le
 * dire — parce qu'il n'y avait rien a verifier.
 *
 * <h2>Le corps est OBLIGATOIRE</h2>
 *
 * Et non optionnel avec un repli sur le profil. Un repli reouvrirait le trou :
 * un profil sans adresse donnerait une commande sans adresse, et le cas le
 * plus frequent — un compte neuf qui commande tout de suite — est justement
 * celui ou le profil est vide.
 *
 * <p>C'est l'ecran qui prerremplit depuis le profil. Lui sait ce qu'il a
 * affiche ; le serveur, non.
 *
 * <h2>Pourquoi ce n'est pas lu chez user-service</h2>
 *
 * Trois raisons. On ne livre pas toujours chez soi — un cadeau, un bureau, un
 * parent. Le passage en caisse est l'appel le plus critique du parcours, et y
 * ajouter une dependance sortante y ajoute un mode de panne. Et une adresse
 * lue au moment de la LECTURE changerait avec le profil, alors qu'une commande
 * doit continuer de dire ou elle a ete livree.
 *
 * @param destinataire qui recoit. Pas forcement l'acheteur
 * @param telephone    OBLIGATOIRE : au Mali, le livreur appelle
 * @param instructions le repere, libre. Souvent la seule chose qui permet de
 *                     trouver
 */
public record PassageEnCaisseRequest(

        @NotBlank(message = "Le nom du destinataire est obligatoire")
        @Size(max = 120) String destinataire,

        /*
         * Un motif LARGE, et c'est delibere.
         *
         * Les numeros arrivent sous toutes les formes — « +223 76 54 32 10 »,
         * « 0022376543210 », « 76543210 » — et ce champ n'est pas un
         * identifiant : c'est une note pour le livreur. Un motif strict
         * refuserait un numero parfaitement appelable et bloquerait la
         * commande au dernier ecran du parcours.
         *
         * La verification du numero de l'acheteur, elle, se fait a
         * l'inscription, par auth-service, sur le numero du COMPTE.
         */
        @NotBlank(message = "Un numero de telephone est obligatoire : le livreur appelle")
        @Size(max = 32)
        @Pattern(regexp = "[0-9+().\\s-]{6,32}",
                message = "Numero de telephone invalide")
        String telephone,

        @NotBlank(message = "L'adresse de livraison est obligatoire")
        @Size(max = 255) String adresse,

        @NotBlank(message = "La ville de livraison est obligatoire")
        @Size(max = 80) String ville,

        /* Nul : tous les pays n'en ont pas, et l'exiger ferait inventer un
           chiffre. */
        @Size(max = 16) String codePostal,

        /*
         * La destination, en ISO 3166-1 alpha-2. Nulle : le service retombe
         * alors sur le pays de l'acheteur, qui est le cas de loin le plus
         * frequent.
         *
         * Majuscules imposees : « ml » et « ML » seraient deux pays
         * differents pour toute requete qui compare, et c'est le genre
         * d'ecart qui ne se voit qu'en production.
         */
        @Pattern(regexp = "[A-Z]{2}", message = "Le pays doit etre un code ISO a 2 lettres majuscules")
        String pays,

        @Size(max = 300) String instructions,

        /*
         * LE POINT DE LIVRAISON, en coordonnees.
         *
         * Nuls dans ce DTO (bornes verifiees seulement s'ils sont presents),
         * mais le service les EXIGE pour facturer la livraison : sans point, on
         * ne peut pas savoir si l'adresse tombe dans une zone couverte, et une
         * personne hors de toute zone ne doit pouvoir ni commander ni payer.
         * L'absence est donc un refus explicite cote service, pas un repli
         * silencieux a zero.
         *
         * C'est l'ecran qui les renseigne (position choisie sur la carte au
         * passage en caisse), comme pour l'adresse texte : lui sait ce qu'il a
         * affiche. La distance est ensuite calculee cote serveur depuis la
         * boutique — le client ne peut pas minorer le frais en mentant sur la
         * distance.
         */
        @DecimalMin(value = "-90", message = "Latitude invalide")
        @DecimalMax(value = "90", message = "Latitude invalide")
        Double destinataireLat,

        @DecimalMin(value = "-180", message = "Longitude invalide")
        @DecimalMax(value = "180", message = "Longitude invalide")
        Double destinataireLng,

        /*
         * Identifiant d'une adresse DU CARNET geo de l'acheteur, quand la
         * livraison en vient (cas courant). Facultatif.
         *
         * S'il est present, order-service charge cette adresse chez geo-service
         * (interne, verifiee comme appartenant a l'acheteur) et tarifie sur SON
         * point GPS d'autorite, au lieu des coordonnees du corps. Ferme la faille
         * ou un client minore le frais en posant un point proche de la boutique
         * tout en se faisant livrer ailleurs. Absent (adresse ponctuelle) : on
         * retombe sur destinataireLat/Lng, comme avant.
         */
        @Size(max = 36) String adresseId) {
}
