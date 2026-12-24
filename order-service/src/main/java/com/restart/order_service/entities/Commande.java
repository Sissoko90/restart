package com.restart.order_service.entities;

import com.restart.order_service.enums.StatutCommande;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une commande : un acheteur, UNE boutique.
 *
 * <h2>Les montants sont figes, y compris le taux de commission</h2>
 *
 * Le taux de Sankadi changera. Une commande passee sous l'ancien taux doit
 * garder SES conditions : recalculer la commission depuis le taux courant
 * reecrirait le passe, et un versement a la boutique ne correspondrait plus a
 * ce qui lui avait ete annonce.
 *
 * <h2>Les dates viennent d'ailleurs</h2>
 *
 * {@code payeeLe} sera constatee par payment-service, {@code expedieeLe} et
 * {@code livreeLe} par logistics-service. Aucun des deux n'existe encore :
 * l'administration Sankadi les pose. La commande ne connait pas l'appelant.
 *
 * <h2>La fenetre de retour est STOCKEE</h2>
 *
 * Et non recalculee depuis {@code livreeLe} plus un delai configure. Le delai
 * changera, et une commande deja livree doit garder la fenetre annoncee a son
 * acheteur. Un message qui annonce une duree differente de l'echeance reelle
 * est un defaut que ce depot a deja rencontre.
 */
@Table("commande")
public class Commande extends BaseEntity {

    private String numero;

    @Column("auth_user_id")
    private String authUserId;

    @Column("boutique_id")
    private UUID boutiqueId;

    private String pays;

    private StatutCommande statut = StatutCommande.A_PAYER;

    @Column("montant_articles")
    private Long montantArticles;

    @Column("commission_taux_pourcent")
    private BigDecimal commissionTauxPourcent;

    @Column("commission_montant")
    private Long commissionMontant;

    @Column("montant_du_a_la_boutique")
    private Long montantDuALaBoutique;

    private String devise;

    /* ----------------------------------------------------------------------
       LA REMISE EST FIGEE A PART

       montant_articles reste BRUT (somme des lignes), et la decomposition
       articles = commission + du_a_la_boutique n'est PAS touchee : elle decrit
       la vente et la commission dessus. L'acheteur paie
       montant_articles - montant_remise. `remise_source` dit qui absorbe la
       remise (PLATEFORME = Sankadi ; BOUTIQUE = la boutique) ; le net
       reellement verse se derivera au moment du versement.
       -------------------------------------------------------------------- */

    @Column("code_promo")
    private String codePromo;

    @Column("montant_remise")
    private Long montantRemise = 0L;

    @Column("remise_source")
    private String remiseSource;

    /*
     * LE FRAIS DE LIVRAISON, facture en plus des articles.
     *
     * Fige a la creation de la commande, calcule cote serveur par geo-service
     * (zone + bareme, distance boutique -> destination) : jamais une valeur
     * venue du navigateur. Entier (XOF n'a pas de centimes), par defaut 0 pour
     * les lignes anterieures a la facturation du frais.
     *
     * Il s'ajoute au net : ce que l'acheteur paie =
     * montant_articles - montant_remise + frais_livraison.
     */
    @Column("frais_livraison")
    private Long fraisLivraison = 0L;

    /* ----------------------------------------------------------------------
       LE PASSAGE EN CAISSE QUI A PRODUIT CETTE COMMANDE

       Un panier donne N commandes (une par boutique) mais ne consomme l'usage
       d'un code promo qu'UNE fois. Les commandes d'un meme passage partagent
       ce passage_id : il permet de ne restituer l'usage qu'au moment ou la
       DERNIERE commande remisee du passage est annulee, et non une fois par
       commande (ce qui rendait l'usage plusieurs fois et laissait contourner
       le plafond du code). Nul pour les commandes anterieures a la migration.
       -------------------------------------------------------------------- */

    @Column("passage_id")
    private UUID passageId;

    @Column("a_payer_jusqu_au")
    private LocalDateTime aPayerJusquAu;

    @Column("payee_le")
    private LocalDateTime payeeLe;

    @Column("expediee_le")
    private LocalDateTime expedieeLe;

    @Column("livree_le")
    private LocalDateTime livreeLe;

    @Column("retour_possible_jusqu_au")
    private LocalDateTime retourPossibleJusquAu;

    @Column("cloturee_le")
    private LocalDateTime clotureeLe;

    @Column("motif_annulation")
    private String motifAnnulation;

    /* ----------------------------------------------------------------------
       L'ADRESSE DE LIVRAISON — UN INSTANTANE

       Copiee a la creation, exactement comme le nom et le prix de chaque
       ligne. Le profil de l'acheteur changera ; cette commande doit continuer
       de dire OU elle a ete livree. Un litige se tranche sur l'adresse du jour
       de la commande, pas sur celle d'aujourd'hui.

       Et on ne livre pas toujours chez soi : un cadeau, un bureau, un parent.
       L'adresse de livraison n'est pas une propriete de la personne.
       -------------------------------------------------------------------- */

    @Column("livraison_destinataire")
    private String livraisonDestinataire;

    /**
     * Obligatoire, et non optionnel : au Mali, le livreur APPELLE.
     *
     * <p>Une adresse sans numero, dans une ville sans plan d'adressage
     * complet, est une adresse qu'on ne trouve pas.
     */
    @Column("livraison_telephone")
    private String livraisonTelephone;

    @Column("livraison_adresse")
    private String livraisonAdresse;

    @Column("livraison_ville")
    private String livraisonVille;

    /** Nul : tous les pays n'en ont pas, et l'exiger ferait inventer un chiffre. */
    @Column("livraison_code_postal")
    private String livraisonCodePostal;

    /**
     * La DESTINATION du colis. Distinct de {@link #pays}, qui est le pays de
     * l'acheteur.
     *
     * <p>Un Malien qui fait livrer au Senegal a deux valeurs differentes.
     * {@code pays} determine sa portee de catalogue et sa fiscalite ;
     * celui-ci determine ou va le colis. Les confondre donnerait soit la
     * mauvaise portee, soit le mauvais colis.
     */
    @Column("livraison_pays")
    private String livraisonPays;

    /**
     * Le repere, libre : « en face de la mairie », « portail bleu apres la
     * pharmacie ».
     *
     * <p>C'est souvent la SEULE chose qui permet de trouver, et aucune liste
     * fermee ne peut la prevoir.
     */
    @Column("livraison_instructions")
    private String livraisonInstructions;

    /* ----------------------------------------------------------------------
       LE POINT DE LIVRAISON, FIGE (V8)

       Resolu a la creation pour calculer le frais (ClientGeo), il etait ensuite
       jete. delivery-service en a besoin pour acheminer et dispatcher : on le
       fige donc, comme le reste de l'adresse. commune/quartier restent nuls
       tant qu'une source fiable ne les renseigne pas — toutes les adresses n'en
       ont pas, et en inventer serait pire que de les laisser vides.
       -------------------------------------------------------------------- */

    @Column("livraison_latitude")
    private Double livraisonLatitude;

    @Column("livraison_longitude")
    private Double livraisonLongitude;

    @Column("livraison_commune")
    private String livraisonCommune;

    @Column("livraison_quartier")
    private String livraisonQuartier;

    public String getNumero() {
        return numero;
    }

    public void setNumero(String numero) {
        this.numero = numero;
    }

    public String getAuthUserId() {
        return authUserId;
    }

    public void setAuthUserId(String authUserId) {
        this.authUserId = authUserId;
    }

    public UUID getBoutiqueId() {
        return boutiqueId;
    }

    public void setBoutiqueId(UUID boutiqueId) {
        this.boutiqueId = boutiqueId;
    }

    public String getPays() {
        return pays;
    }

    public void setPays(String pays) {
        this.pays = pays;
    }

    public StatutCommande getStatut() {
        return statut;
    }

    public void setStatut(StatutCommande statut) {
        this.statut = statut;
    }

    public Long getMontantArticles() {
        return montantArticles;
    }

    public void setMontantArticles(Long montantArticles) {
        this.montantArticles = montantArticles;
    }

    public BigDecimal getCommissionTauxPourcent() {
        return commissionTauxPourcent;
    }

    public void setCommissionTauxPourcent(BigDecimal commissionTauxPourcent) {
        this.commissionTauxPourcent = commissionTauxPourcent;
    }

    public Long getCommissionMontant() {
        return commissionMontant;
    }

    public void setCommissionMontant(Long commissionMontant) {
        this.commissionMontant = commissionMontant;
    }

    public Long getMontantDuALaBoutique() {
        return montantDuALaBoutique;
    }

    public void setMontantDuALaBoutique(Long montantDuALaBoutique) {
        this.montantDuALaBoutique = montantDuALaBoutique;
    }

    public String getDevise() {
        return devise;
    }

    public void setDevise(String devise) {
        this.devise = devise;
    }

    public String getCodePromo() {
        return codePromo;
    }

    public void setCodePromo(String codePromo) {
        this.codePromo = codePromo;
    }

    public Long getMontantRemise() {
        return montantRemise;
    }

    public void setMontantRemise(Long montantRemise) {
        this.montantRemise = montantRemise;
    }

    public String getRemiseSource() {
        return remiseSource;
    }

    public void setRemiseSource(String remiseSource) {
        this.remiseSource = remiseSource;
    }

    public Long getFraisLivraison() {
        return fraisLivraison;
    }

    public void setFraisLivraison(Long fraisLivraison) {
        this.fraisLivraison = fraisLivraison;
    }

    public UUID getPassageId() {
        return passageId;
    }

    public void setPassageId(UUID passageId) {
        this.passageId = passageId;
    }

    public LocalDateTime getAPayerJusquAu() {
        return aPayerJusquAu;
    }

    public void setAPayerJusquAu(LocalDateTime aPayerJusquAu) {
        this.aPayerJusquAu = aPayerJusquAu;
    }

    public LocalDateTime getPayeeLe() {
        return payeeLe;
    }

    public void setPayeeLe(LocalDateTime payeeLe) {
        this.payeeLe = payeeLe;
    }

    public LocalDateTime getExpedieeLe() {
        return expedieeLe;
    }

    public void setExpedieeLe(LocalDateTime expedieeLe) {
        this.expedieeLe = expedieeLe;
    }

    public LocalDateTime getLivreeLe() {
        return livreeLe;
    }

    public void setLivreeLe(LocalDateTime livreeLe) {
        this.livreeLe = livreeLe;
    }

    public LocalDateTime getRetourPossibleJusquAu() {
        return retourPossibleJusquAu;
    }

    public void setRetourPossibleJusquAu(LocalDateTime retourPossibleJusquAu) {
        this.retourPossibleJusquAu = retourPossibleJusquAu;
    }

    public LocalDateTime getClotureeLe() {
        return clotureeLe;
    }

    public void setClotureeLe(LocalDateTime clotureeLe) {
        this.clotureeLe = clotureeLe;
    }

    public String getMotifAnnulation() {
        return motifAnnulation;
    }

    public void setMotifAnnulation(String motifAnnulation) {
        this.motifAnnulation = motifAnnulation;
    }

    public String getLivraisonDestinataire() {
        return livraisonDestinataire;
    }

    public void setLivraisonDestinataire(String livraisonDestinataire) {
        this.livraisonDestinataire = livraisonDestinataire;
    }

    public String getLivraisonTelephone() {
        return livraisonTelephone;
    }

    public void setLivraisonTelephone(String livraisonTelephone) {
        this.livraisonTelephone = livraisonTelephone;
    }

    public String getLivraisonAdresse() {
        return livraisonAdresse;
    }

    public void setLivraisonAdresse(String livraisonAdresse) {
        this.livraisonAdresse = livraisonAdresse;
    }

    public String getLivraisonVille() {
        return livraisonVille;
    }

    public void setLivraisonVille(String livraisonVille) {
        this.livraisonVille = livraisonVille;
    }

    public String getLivraisonCodePostal() {
        return livraisonCodePostal;
    }

    public void setLivraisonCodePostal(String livraisonCodePostal) {
        this.livraisonCodePostal = livraisonCodePostal;
    }

    public String getLivraisonPays() {
        return livraisonPays;
    }

    public void setLivraisonPays(String livraisonPays) {
        this.livraisonPays = livraisonPays;
    }

    public String getLivraisonInstructions() {
        return livraisonInstructions;
    }

    public void setLivraisonInstructions(String livraisonInstructions) {
        this.livraisonInstructions = livraisonInstructions;
    }

    public Double getLivraisonLatitude() {
        return livraisonLatitude;
    }

    public void setLivraisonLatitude(Double livraisonLatitude) {
        this.livraisonLatitude = livraisonLatitude;
    }

    public Double getLivraisonLongitude() {
        return livraisonLongitude;
    }

    public void setLivraisonLongitude(Double livraisonLongitude) {
        this.livraisonLongitude = livraisonLongitude;
    }

    public String getLivraisonCommune() {
        return livraisonCommune;
    }

    public void setLivraisonCommune(String livraisonCommune) {
        this.livraisonCommune = livraisonCommune;
    }

    public String getLivraisonQuartier() {
        return livraisonQuartier;
    }

    public void setLivraisonQuartier(String livraisonQuartier) {
        this.livraisonQuartier = livraisonQuartier;
    }
}
