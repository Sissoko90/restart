package com.restart.order_service.entities;

import com.restart.order_service.enums.PorteePromo;
import com.restart.order_service.enums.StatutPromo;
import com.restart.order_service.enums.TypePromo;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un code promo : une reduction sur le total d'une commande.
 *
 * <h2>Deux portees, deux financeurs</h2>
 *
 * {@link PorteePromo#PLATEFORME} : cree par l'admin, applicable a tout le
 * panier, absorbe par Sankadi. {@link PorteePromo#BOUTIQUE} : demande par une
 * boutique pour sa visibilite, applicable a ses seuls articles, absorbe par
 * elle.
 *
 * <h2>Le compteur d'usage est une donnee partagee</h2>
 *
 * {@code usageCount} est incremente a chaque commande qui applique le code, UNE
 * fois par panier, de facon atomique dans le depot (jamais par lecture-puis-
 * ecriture, qui perdrait des increments concurrents).
 */
@Table("promo_code")
public class PromoCode extends BaseEntity {

    /** Normalise en MAJUSCULES, unique. C'est ce que l'acheteur saisit. */
    private String code;

    private PorteePromo portee;

    /** La boutique concernee pour une portee BOUTIQUE ; nul pour PLATEFORME. */
    @Column("boutique_id")
    private UUID boutiqueId;

    private TypePromo type;

    /** Pourcentage (1..100) si POURCENT, montant en unites mineures si FIXE. */
    private Long valeur;

    /** Montant minimum de commande pour que le code s'applique (0 = aucun). */
    @Column("montant_min")
    private Long montantMin;

    /** Debut de validite ; nul = immediat. */
    private LocalDateTime debut;

    /** Fin de validite ; nul = sans echeance. */
    private LocalDateTime fin;

    private boolean actif;

    /** Plafond d'utilisations global ; nul = illimite. */
    @Column("usage_max")
    private Long usageMax;

    @Column("usage_count")
    private long usageCount;

    /** Visible parmi les promotions de l'accueil. */
    @Column("visible_accueil")
    private boolean visibleAccueil;

    private StatutPromo statut;

    @Column("motif_refus")
    private String motifRefus;

    /** L'utilisateur (vendeur) a l'origine d'une demande BOUTIQUE ; nul sinon. */
    @Column("demande_par")
    private String demandePar;

    private String libelle;

    private String description;

    /** Devise d'un montant FIXE ; nul pour un POURCENT. */
    private String devise;

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public PorteePromo getPortee() {
        return portee;
    }

    public void setPortee(PorteePromo portee) {
        this.portee = portee;
    }

    public UUID getBoutiqueId() {
        return boutiqueId;
    }

    public void setBoutiqueId(UUID boutiqueId) {
        this.boutiqueId = boutiqueId;
    }

    public TypePromo getType() {
        return type;
    }

    public void setType(TypePromo type) {
        this.type = type;
    }

    public Long getValeur() {
        return valeur;
    }

    public void setValeur(Long valeur) {
        this.valeur = valeur;
    }

    public Long getMontantMin() {
        return montantMin;
    }

    public void setMontantMin(Long montantMin) {
        this.montantMin = montantMin;
    }

    public LocalDateTime getDebut() {
        return debut;
    }

    public void setDebut(LocalDateTime debut) {
        this.debut = debut;
    }

    public LocalDateTime getFin() {
        return fin;
    }

    public void setFin(LocalDateTime fin) {
        this.fin = fin;
    }

    public boolean isActif() {
        return actif;
    }

    public void setActif(boolean actif) {
        this.actif = actif;
    }

    public Long getUsageMax() {
        return usageMax;
    }

    public void setUsageMax(Long usageMax) {
        this.usageMax = usageMax;
    }

    public long getUsageCount() {
        return usageCount;
    }

    public void setUsageCount(long usageCount) {
        this.usageCount = usageCount;
    }

    public boolean isVisibleAccueil() {
        return visibleAccueil;
    }

    public void setVisibleAccueil(boolean visibleAccueil) {
        this.visibleAccueil = visibleAccueil;
    }

    public StatutPromo getStatut() {
        return statut;
    }

    public void setStatut(StatutPromo statut) {
        this.statut = statut;
    }

    public String getMotifRefus() {
        return motifRefus;
    }

    public void setMotifRefus(String motifRefus) {
        this.motifRefus = motifRefus;
    }

    public String getDemandePar() {
        return demandePar;
    }

    public void setDemandePar(String demandePar) {
        this.demandePar = demandePar;
    }

    public String getLibelle() {
        return libelle;
    }

    public void setLibelle(String libelle) {
        this.libelle = libelle;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDevise() {
        return devise;
    }

    public void setDevise(String devise) {
        this.devise = devise;
    }
}
