package com.restart.delivery_service.enums;

import java.util.Set;

/**
 * Le cycle de vie d'une livraison, et les seules transitions permises.
 *
 * <h2>La machine est DANS l'énumération</h2>
 *
 * Les transitions légales sont déclarées ici, à côté des états, jamais
 * dispersées en {@code if} dans les services — même discipline que
 * {@code order-service.MachineDeCommande}. Un état ajouté sans sa règle de
 * transition devient visible : il n'a ni prédécesseur ni successeur, et
 * {@code MachineDeLivraisonTest} le refuse.
 *
 * <h2>Le fil conducteur</h2>
 *
 * {@code CREEE → DEVIS → CONFIRMEE → PRETE_RETRAIT → AFFECTEE → COLLECTEE →
 * EN_LIVRAISON → LIVREE → CLOTUREE}. Trois issues hors de ce fil :
 * {@link #ANNULEE} (avant la remise au livreur), {@link #ECHOUEE} (tentative
 * manquée, RÉCUPÉRABLE : nouvel essai ou retour) et {@link #RETOUR} (le colis
 * revient à la boutique, terminal).
 */
public enum StatutLivraison {

    /** Créée par l'événement {@code order.paid}, destination figée en instantané. */
    CREEE,

    /** Devis calculé (frais client porté par la commande, rémunération partenaire versionnée). */
    DEVIS,

    /** La mission est confirmée et entre dans le flux de préparation. */
    CONFIRMEE,

    /** La boutique déclare le colis prêt à être retiré : dispatchable. */
    PRETE_RETRAIT,

    /** Un livreur / partenaire a accepté l'offre (verrou anti-double-affectation). */
    AFFECTEE,

    /** Le colis est récupéré chez la boutique. */
    COLLECTEE,

    /** En cours d'acheminement vers le destinataire. */
    EN_LIVRAISON,

    /** Remise constatée par preuve (OTP vérifié) : la fenêtre de clôture s'ouvre. */
    LIVREE,

    /** Mission close : la ligne de règlement est « à régler ». */
    CLOTUREE,

    /** Avant la remise au livreur, ou par décision de Sankadi. */
    ANNULEE,

    /**
     * Tentative manquée (absent, refus, adresse introuvable). RÉCUPÉRABLE : un
     * nouvel essai ({@link #EN_LIVRAISON}) ou un retour ({@link #RETOUR}).
     */
    ECHOUEE,

    /** Le colis revient à la boutique. Terminal. */
    RETOUR;

    /**
     * Les états accessibles depuis celui-ci.
     *
     * <p>Déclaré en méthode et non en champ : un champ initialisé avec des
     * constantes de la même énumération lève une {@code NullPointerException} au
     * chargement de la classe, les constantes n'étant pas encore construites.
     */
    public Set<StatutLivraison> suivantsPossibles() {
        return switch (this) {
            case CREEE -> Set.of(DEVIS, ANNULEE);
            case DEVIS -> Set.of(CONFIRMEE, ANNULEE);
            case CONFIRMEE -> Set.of(PRETE_RETRAIT, ANNULEE);
            case PRETE_RETRAIT -> Set.of(AFFECTEE, ANNULEE);
            // Réaffectation : une offre expirée ou refusée renvoie la mission
            // dans le vivier dispatchable (PRETE_RETRAIT), sans repartir du devis.
            case AFFECTEE -> Set.of(COLLECTEE, PRETE_RETRAIT, ANNULEE);
            // Une fois le colis collecté, plus d'annulation : il est parti. Le
            // recours est l'échec puis le retour, pas l'annulation.
            case COLLECTEE -> Set.of(EN_LIVRAISON, ECHOUEE);
            case EN_LIVRAISON -> Set.of(LIVREE, ECHOUEE);
            case LIVREE -> Set.of(CLOTUREE, RETOUR);
            // ECHOUEE n'est pas terminal : un second essai, ou le retour boutique.
            case ECHOUEE -> Set.of(EN_LIVRAISON, RETOUR);
            // Trois états terminaux. Une mission close ne rouvre pas : sa ligne de
            // règlement est posée, et un retour en arrière après un versement
            // produirait un versement en double.
            case CLOTUREE, ANNULEE, RETOUR -> Set.of();
        };
    }

    public boolean peutAllerVers(StatutLivraison cible) {
        return suivantsPossibles().contains(cible);
    }

    /** Aucun état ne succède à celui-ci. */
    public boolean estTerminal() {
        return suivantsPossibles().isEmpty();
    }

    /**
     * Le colis a-t-il quitté la boutique ? Au-delà, l'annulation n'est plus
     * possible (le recours est l'échec ou le retour), et une preuve de remise
     * est requise pour atteindre {@link #LIVREE}.
     */
    public boolean colisEnMain() {
        return this == COLLECTEE || this == EN_LIVRAISON;
    }

    /**
     * Une position en temps réel (P3) a-t-elle un sens dans cet état ? De
     * l'affectation à la remise : un livreur est en route, sa position vit.
     *
     * <p>Avant {@link #AFFECTEE} aucun livreur n'est en charge ; après
     * {@link #EN_LIVRAISON} la course est finie (livrée, échouée, annulée,
     * retournée) et la dernière position n'a plus d'objet. Deux usages de cette
     * frontière : {@code LivraisonService} refuse un relevé hors de ces états,
     * et {@code MachineDeLivraison} purge la position dès qu'une transition la
     * franchit vers l'extérieur.
     */
    public boolean suiviPertinent() {
        return this == AFFECTEE || this == COLLECTEE || this == EN_LIVRAISON;
    }
}
