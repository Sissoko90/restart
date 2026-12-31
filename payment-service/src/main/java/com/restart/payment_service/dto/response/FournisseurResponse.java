package com.restart.payment_service.dto.response;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

/**
 * Vue ADMIN d'un fournisseur : sa politique + {@code configure} (ses secrets
 * sont-ils présents en environnement ?). Ne porte JAMAIS les secrets eux-mêmes.
 */
@Data
@Builder
public class FournisseurResponse {
    private String code;
    private String libelle;
    private boolean actif;
    private boolean defaut;
    private int ordre;
    private String devise;
    private BigDecimal montantMin;
    private BigDecimal montantMax;
    /** Les secrets requis sont-ils configurés (donc activable) ? */
    private boolean configure;
}
