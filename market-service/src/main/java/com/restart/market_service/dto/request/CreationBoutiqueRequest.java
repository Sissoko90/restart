package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * La demande d'ouverture d'une boutique.
 *
 * <h2>Ce qui n'y figure PAS : le pays</h2>
 *
 * Il est lu chez user-service. C'est lui qui decide de la visibilite des
 * produits : le laisser saisir permettrait a quiconque d'elargir sa portee en
 * se declarant d'ailleurs.
 *
 * <h2>Ni le statut</h2>
 *
 * Une boutique nait EN_ATTENTE, et seule la moderation en change. L'accepter
 * ici ferait d'un champ de formulaire une approbation.
 */
public record CreationBoutiqueRequest(
        @NotBlank(message = "Le nom de la boutique est requis")
        @Size(max = 160, message = "Le nom ne peut depasser 160 caracteres")
        String nom,

        @NotBlank(message = "La description de la boutique est requise")
        @Size(min = 20, max = 4000,
                message = "La description doit faire au moins 20 caracteres et au plus 4000")
        String description,

        @NotBlank(message = "Le numero RCCM est requis")
        @Size(max = 64, message = "Le RCCM ne peut depasser 64 caracteres")
        String rccm,

        @NotBlank(message = "Le numero NIF est requis")
        @Size(max = 64, message = "Le NIF ne peut depasser 64 caracteres")
        String nif,

        @Size(max = 120) String ville,
        @Size(max = 500) String adresse,
        @Size(max = 32) String telephone,

        @Email(message = "L'adresse e-mail n'est pas valide")
        @Size(max = 160, message = "L'e-mail ne peut depasser 160 caracteres")
        String email,

        /**
         * Le LOGO et la COUVERTURE : des identifiants de document media-service,
         * pas des fichiers. L'interface televerse l'image chez media-service, en
         * recupere l'identifiant, et l'envoie ici — comme pour les photos de
         * produit. {@code null} efface l'image ; absente a la modification, elle
         * doit donc etre RENVOYEE telle quelle pour ne pas disparaitre.
         */
        @Size(max = 64, message = "Identifiant de logo invalide")
        String logoDocumentId,

        @Size(max = 64, message = "Identifiant de couverture invalide")
        String couvertureDocumentId,

        /**
         * La version des CGV + politique de SanKadi acceptee a l'OUVERTURE.
         *
         * <p>Pas de {@code @NotBlank} : ce DTO sert aussi a la MODIFICATION, qui ne
         * redemande pas le consentement. C'est {@code creer()} qui l'exige et le
         * compare a la version courante — accepter une version perimee est refuse.
         */
        @Size(max = 32, message = "Version de conditions invalide")
        String conditionsVersion) {
}
