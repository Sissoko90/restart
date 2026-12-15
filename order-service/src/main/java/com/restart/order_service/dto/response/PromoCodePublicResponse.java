package com.restart.order_service.dto.response;

import com.restart.order_service.enums.PorteePromo;
import com.restart.order_service.enums.TypePromo;

import java.util.UUID;

/**
 * Un code promo tel qu'affiche a l'accueil.
 *
 * <p>Vue PUBLIQUE, volontairement etroite : le code, de quoi l'expliquer, et
 * pour un code de boutique l'identite de la boutique concernee. Jamais le
 * compteur d'usage, le plafond, ni la fenetre brute — ce sont des details
 * d'exploitation.
 */
public record PromoCodePublicResponse(
        String code,
        PorteePromo portee,
        UUID boutiqueId,
        TypePromo type,
        long valeur,
        long montantMin,
        String devise,
        String libelle,
        String description) {
}
