package com.restart.payment_service.dto.response;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Vue UTILISATEUR d'un fournisseur ACTIF, pour l'écran de choix du moyen de
 * paiement. Ni secret, ni état de configuration interne.
 */
@Data
@Builder
public class FournisseurPublicResponse {
    private String code;
    private String libelle;
    private boolean defaut;
    private int ordre;
    private String devise;
    private BigDecimal montantMin;
    private BigDecimal montantMax;
}
