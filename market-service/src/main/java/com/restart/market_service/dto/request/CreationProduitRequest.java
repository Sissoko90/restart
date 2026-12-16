package com.restart.market_service.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.UUID;

/**
 * La creation ou la mise a jour d'un produit.
 *
 * <h2>Ni le pays, ni le statut de moderation</h2>
 *
 * Le pays vient de la boutique. Le statut vient de la moderation : un produit
 * cree ou modifie repart EN_ATTENTE, faute de quoi il suffirait de publier un
 * article anodin puis de le remplacer.
 *
 * <h2>Le prix est un ENTIER</h2>
 *
 * En plus petite unite monetaire. L'arithmetique decimale approchee sur de
 * l'argent finit toujours par couter un centime a quelqu'un.
 */
public record CreationProduitRequest(
        @NotBlank(message = "Le nom du produit est requis")
        @Size(max = 200) String nom,

        @Size(max = 20000) String description,

        // Borne haute obligatoire : sans elle, un prix proche de Long.MAX_VALUE
        // ferait deborder « prixUnitaire * quantite » au calcul du total d'une
        // commande. Un milliard d'unites est au-dela de tout prix reel en FCFA.
        @NotNull(message = "Le prix est requis")
        @PositiveOrZero(message = "Le prix ne peut etre negatif")
        @Max(value = 1_000_000_000L, message = "Le prix ne peut depasser 1 000 000 000")
        Long prix,

        @Size(min = 3, max = 3, message = "La devise suit la norme ISO 4217")
        String devise,

        UUID categorieId,

        // Les deux CANAUX de vente, independants. Au moins un doit etre vrai —
        // verifie dans le service, pas par annotation (deux champs lies).
        @NotNull(message = "Le canal particulier est requis (true/false)")
        Boolean accessibleParticulier,

        @NotNull(message = "Le canal professionnel est requis (true/false)")
        Boolean accessiblePro) {
}
