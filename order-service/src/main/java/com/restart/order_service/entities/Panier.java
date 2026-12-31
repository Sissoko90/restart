package com.restart.order_service.entities;

import com.restart.order_service.enums.StatutPanier;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/** Le panier courant d'un acheteur. Un seul ouvert a la fois, par index unique partiel. */
@Table("panier")
public class Panier extends BaseEntity {

    @Column("auth_user_id")
    private String authUserId;

    private StatutPanier statut = StatutPanier.OUVERT;

    /** Le code promo applique au panier, ou nul. Normalise en MAJUSCULES. */
    @Column("code_promo")
    private String codePromo;

    public String getAuthUserId() {
        return authUserId;
    }

    public String getCodePromo() {
        return codePromo;
    }

    public void setCodePromo(String codePromo) {
        this.codePromo = codePromo;
    }

    public void setAuthUserId(String authUserId) {
        this.authUserId = authUserId;
    }

    public StatutPanier getStatut() {
        return statut;
    }

    public void setStatut(StatutPanier statut) {
        this.statut = statut;
    }
}
