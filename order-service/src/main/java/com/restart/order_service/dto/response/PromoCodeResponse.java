package com.restart.order_service.dto.response;

import com.restart.order_service.enums.PorteePromo;
import com.restart.order_service.enums.StatutPromo;
import com.restart.order_service.enums.TypePromo;

import java.time.LocalDateTime;
import java.util.UUID;

/** Un code promo, vue complete de l'administration. */
public record PromoCodeResponse(
        UUID id,
        String code,
        PorteePromo portee,
        UUID boutiqueId,
        TypePromo type,
        long valeur,
        long montantMin,
        LocalDateTime debut,
        LocalDateTime fin,
        boolean actif,
        Long usageMax,
        long usageCount,
        boolean visibleAccueil,
        StatutPromo statut,
        String motifRefus,
        String demandePar,
        String libelle,
        String description,
        String devise,
        LocalDateTime creeLe,
        LocalDateTime majLe) {
}
