package com.restart.payment_service.dto.request;

import lombok.Data;

import java.math.BigDecimal;

/**
 * Mise à jour PARTIELLE de la politique d'un fournisseur (admin). Tout champ
 * nul est laissé inchangé. AUCUN secret ici.
 */
@Data
public class MajFournisseurRequest {
    private Boolean actif;
    private Boolean defaut;
    private Integer ordre;
    private String libelle;
    private BigDecimal montantMin;
    private BigDecimal montantMax;
}
