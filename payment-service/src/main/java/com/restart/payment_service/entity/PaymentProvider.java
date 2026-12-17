package com.restart.payment_service.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * La POLITIQUE d'un fournisseur de paiement : activé ou non, défaut, ordre
 * d'affichage, bornes de montant. AUCUN secret ici — les clés vivent en
 * variables d'environnement (voir config-repo), jamais en base.
 *
 * <p>Clé primaire = le code du fournisseur (une ligne par fournisseur). La clé
 * étant assignée par l'application, {@link Persistable} évite l'UPDATE à vide
 * d'une ligne jamais insérée (piège R2DBC).
 */
@Table("payment_provider")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentProvider implements Persistable<String> {

    /** Nom de {@link com.restart.payment_service.enums.CodeFournisseur}. */
    @Id
    private String code;

    private String libelle;

    private boolean actif;

    private boolean defaut;

    private int ordre;

    private String devise;

    @Column("montant_min")
    private BigDecimal montantMin;

    @Column("montant_max")
    private BigDecimal montantMax;

    @Column("created_at")
    private Instant createdAt;

    @Column("updated_at")
    private Instant updatedAt;

    @Transient
    @Builder.Default
    private boolean newEntity = true;

    @Override
    public String getId() {
        return code;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    public void markNotNew() {
        this.newEntity = false;
    }
}
