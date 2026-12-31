package com.restart.order_service.service;

import com.restart.order_service.dto.request.CreationPromoRequest;
import com.restart.order_service.dto.request.DemandeBoutiquePromoRequest;
import com.restart.order_service.dto.request.MajPromoRequest;
import com.restart.order_service.dto.response.PromoCodePublicResponse;
import com.restart.order_service.dto.response.PromoCodeResponse;
import com.restart.order_service.entities.PromoCode;
import com.restart.order_service.enums.PorteePromo;
import com.restart.order_service.enums.StatutPromo;
import com.restart.order_service.enums.TypePromo;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.exception.RefusExplique;
import com.restart.order_service.repository.PromoCodeRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Le DETENTEUR UNIQUE de la logique des codes promo.
 *
 * <h2>Qui absorbe la remise, et pourquoi ce n'est PAS dans la decomposition</h2>
 *
 * Un code PLATEFORME est absorbe par Sankadi : il s'applique a tout le panier,
 * et la boutique reste payee plein. Un code BOUTIQUE est absorbe par la boutique :
 * il ne s'applique qu'a ses articles, et c'est elle qui en paie le cout. Dans
 * les DEUX cas la remise est figee A PART sur la commande ({@code montant_remise}),
 * sans toucher {@code articles = commission + du} : cet invariant decrit la
 * vente, pas l'encaissement. Le net reellement verse se derive au versement.
 *
 * <h2>Le plafond est garde a l'ECRITURE, pas a la lecture</h2>
 *
 * {@link #honorerUnUsage(PromoCode)} incremente le compteur en une requete
 * atomique conditionnelle : c'est le seul point qui autorise reellement un
 * usage. Les verifications d'affichage sont best-effort et ne protegent rien a
 * elles seules — deux paniers concurrents les passeraient tous les deux.
 */
@Service
public class ServiceDePromo {

    private final PromoCodeRepository codes;

    public ServiceDePromo(PromoCodeRepository codes) {
        this.codes = codes;
    }

    /** Le resultat d'une evaluation : le code valide et la remise calculee. */
    public record Evaluation(PromoCode code, long remise) {
    }

    private static String normaliser(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

    /* =====================================================================
       EVALUATION (panier + passage en caisse)
       ===================================================================== */

    /**
     * Evalue un code contre le panier : rend le code valide et la remise, ou une
     * erreur EXPLIQUEE (BAD_REQUEST) si le code ne s'applique pas. STRICT : a
     * utiliser a l'application au panier et au passage en caisse.
     *
     * @param sousTotauxParBoutique montant disponible par boutique, en unites mineures
     * @param total                 somme de tous les sous-totaux
     */
    public Mono<Evaluation> evaluer(String code, Map<UUID, Long> sousTotauxParBoutique,
                                    Map<UUID, String> deviseParBoutique, long total) {
        String norme = normaliser(code);
        if (norme == null || norme.isBlank()) {
            return Mono.error(RefusExplique.demandeInvalide("Code promo manquant"));
        }
        return codes.findByCode(norme)
                .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Code promo inconnu")))
                .map(c -> {
                    long applicable = sousTotalApplicable(c, sousTotauxParBoutique, total);
                    String devise = deviseApplicable(c, sousTotauxParBoutique, deviseParBoutique);
                    verifierUtilisable(c, applicable, devise);
                    return new Evaluation(c, remisePour(c, applicable));
                });
    }

    /** Best-effort pour l'AFFICHAGE : la remise, ou 0 si le code ne s'applique plus. */
    public Mono<Long> remiseBestEffort(String code, Map<UUID, Long> sousTotauxParBoutique,
                                       Map<UUID, String> deviseParBoutique, long total) {
        if (code == null) {
            return Mono.just(0L);
        }
        return evaluer(code, sousTotauxParBoutique, deviseParBoutique, total)
                .map(Evaluation::remise)
                .onErrorReturn(0L);
    }

    private long sousTotalApplicable(PromoCode c, Map<UUID, Long> parBoutique, long total) {
        if (c.getPortee() == PorteePromo.BOUTIQUE) {
            return parBoutique.getOrDefault(c.getBoutiqueId(), 0L);
        }
        return total;
    }

    /**
     * La devise sur laquelle le code s'applique.
     *
     * <p>BOUTIQUE : celle de sa boutique. PLATEFORME : la devise COMMUNE des
     * boutiques qui ont un montant ; {@code null} si elles divergent — un code
     * plateforme ne s'applique pas a un panier multi-devises, et
     * {@link #verifierUtilisable} le refuse alors. Sans ce controle, un montant
     * fixe de 15 000 XOF se retrancherait d'un sous-total dans une autre monnaie,
     * et un pourcentage se calculerait sur une somme de devises differentes.
     */
    private String deviseApplicable(PromoCode c, Map<UUID, Long> parBoutique,
                                    Map<UUID, String> deviseParBoutique) {
        if (c.getPortee() == PorteePromo.BOUTIQUE) {
            return deviseParBoutique.get(c.getBoutiqueId());
        }
        String commune = null;
        for (Map.Entry<UUID, Long> e : parBoutique.entrySet()) {
            if (e.getValue() == null || e.getValue() <= 0) {
                continue;
            }
            String d = deviseParBoutique.get(e.getKey());
            if (commune == null) {
                commune = d;
            } else if (d != null && !commune.equalsIgnoreCase(d)) {
                return null;   // devises divergentes
            }
        }
        return commune;
    }

    /** Leve une erreur expliquee si le code ne peut pas s'appliquer. */
    private void verifierUtilisable(PromoCode c, long sousTotalApplicable, String deviseApplicable) {
        if (c.getStatut() != StatutPromo.APPROUVE) {
            throw RefusExplique.demandeInvalide("Ce code promo n'est pas disponible");
        }
        if (!c.isActif()) {
            throw RefusExplique.demandeInvalide("Ce code promo est desactive");
        }
        LocalDateTime maintenant = LocalDateTime.now();
        if (c.getDebut() != null && c.getDebut().isAfter(maintenant)) {
            throw RefusExplique.demandeInvalide("Ce code promo n'est pas encore actif");
        }
        if (c.getFin() != null && !c.getFin().isAfter(maintenant)) {
            throw RefusExplique.demandeInvalide("Ce code promo a expire");
        }
        if (c.getUsageMax() != null && c.getUsageCount() >= c.getUsageMax()) {
            throw RefusExplique.demandeInvalide("Ce code promo a atteint sa limite d'utilisation");
        }
        if (c.getPortee() == PorteePromo.BOUTIQUE && sousTotalApplicable <= 0) {
            throw RefusExplique.demandeInvalide(
                    "Ce code ne s'applique a aucun article de votre panier");
        }
        // CONTROLE DE DEVISE. Un code plateforme sur un panier multi-devises rend
        // `deviseApplicable` nul : on refuse plutot que de sommer des monnaies
        // differentes. Un montant FIXE doit de plus etre dans la MEME devise que
        // ce a quoi il s'applique, sinon on retrancherait 15 000 d'une autre
        // monnaie. Un pourcentage, lui, est sans unite une fois la devise unique.
        if (deviseApplicable == null) {
            throw RefusExplique.demandeInvalide(
                    "Ce code ne s'applique pas a un panier de plusieurs devises");
        }
        if (c.getType() == TypePromo.FIXE
                && (c.getDevise() == null || !c.getDevise().equalsIgnoreCase(deviseApplicable))) {
            throw RefusExplique.demandeInvalide("Ce code ne s'applique pas a cette devise");
        }
        long min = c.getMontantMin() == null ? 0L : c.getMontantMin();
        if (sousTotalApplicable < min) {
            throw RefusExplique.demandeInvalide(
                    "Ce code demande un minimum de " + min + " sur les articles concernes");
        }
    }

    /** La remise, bornee au sous-total applicable (une remise ne depasse pas ce qu'on paie). */
    private long remisePour(PromoCode c, long sousTotalApplicable) {
        long brute = c.getType() == TypePromo.POURCENT
                ? BigDecimal.valueOf(sousTotalApplicable)
                        .multiply(BigDecimal.valueOf(c.getValeur()))
                        .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN)
                        .longValueExact()
                : c.getValeur();
        return Math.min(brute, sousTotalApplicable);
    }

    /**
     * Repartit la remise totale sur les commandes du panier.
     *
     * <ul>
     *   <li>BOUTIQUE : toute la remise sur la commande de sa boutique ;</li>
     *   <li>PLATEFORME : proportionnellement au montant de chaque commande ; la
     *       DERNIERE absorbe l'arrondi, pour que la somme des parts egale
     *       exactement la remise totale.</li>
     * </ul>
     *
     * @param montantParBoutique montant brut (articles) de chaque commande, dans
     *                           l'ordre d'ecriture
     */
    public Map<UUID, Long> repartir(PromoCode c, long remiseTotale,
                                    LinkedHashMap<UUID, Long> montantParBoutique) {
        Map<UUID, Long> parts = new LinkedHashMap<>();
        if (remiseTotale <= 0) {
            return parts;
        }
        if (c.getPortee() == PorteePromo.BOUTIQUE) {
            parts.put(c.getBoutiqueId(), remiseTotale);
            return parts;
        }
        long base = montantParBoutique.values().stream().mapToLong(Long::longValue).sum();
        if (base <= 0) {
            return parts;
        }
        long cumul = 0L;
        List<UUID> cles = List.copyOf(montantParBoutique.keySet());
        for (int i = 0; i < cles.size(); i++) {
            UUID boutique = cles.get(i);
            long montant = montantParBoutique.get(boutique);
            long part;
            if (i == cles.size() - 1) {
                part = remiseTotale - cumul;   // la derniere absorbe l'arrondi
            } else {
                part = BigDecimal.valueOf(remiseTotale)
                        .multiply(BigDecimal.valueOf(montant))
                        .divide(BigDecimal.valueOf(base), 0, RoundingMode.DOWN)
                        .longValueExact();
            }
            // Une part ne depasse JAMAIS le montant de sa commande : la contrainte
            // commande_remise_bornee l'exige (montant_remise <= montant_articles).
            // Dans un cas extreme (code 100 % reparti sur plusieurs boutiques dont
            // une minuscule absorbe l'arrondi), le plafonnement peut laisser une
            // fraction non appliquee — assume, et sans effet pour les remises
            // reelles.
            part = Math.max(0L, Math.min(part, montant));
            cumul += part;
            if (part > 0) {
                parts.put(boutique, part);
            }
        }
        return parts;
    }

    /**
     * Consomme UN usage du code, de facon atomique. Rend le code si l'usage a ete
     * accorde ; une erreur EXPLIQUEE si le plafond est atteint entre l'evaluation
     * et ici (course entre deux paniers).
     */
    public Mono<PromoCode> honorerUnUsage(PromoCode c) {
        return codes.incrementerUsage(c.getId())
                .flatMap(touchees -> touchees > 0
                        ? Mono.just(c)
                        : Mono.error(RefusExplique.demandeInvalide(
                                "Ce code promo a atteint sa limite d'utilisation")));
    }

    /**
     * RESTITUE l'usage consomme pour un code, retrouve par sa chaine.
     *
     * <p>Contrepartie de {@link #honorerUnUsage(PromoCode)} : l'usage est debite
     * au passage en caisse, et une commande annulee (par l'acheteur ou par le
     * balayeur des impayes) ne doit pas le retenir, sans quoi un code a plafond
     * se bloquerait de lui-meme sur des ventes qui n'ont pas eu lieu. Appele
     * aussi en compensation quand l'ecriture des commandes echoue apres
     * l'increment.
     *
     * <p>La decrementation est atomique et bornee a zero (voir
     * {@code restituerUsageParCode}). L'appelant ne passe le code QUE si la
     * commande en portait reellement un : une commande sans code n'a aucun usage
     * a rendre.
     *
     * <p>LIMITE CONNUE : un code PLATEFORME reparti sur plusieurs boutiques pose
     * son code sur chacune des commandes du panier, alors que l'usage n'a ete
     * debite qu'UNE fois. Annuler ces commandes une a une restituerait donc
     * davantage que le seul usage consomme. Le plancher {@code usage_count > 0}
     * empeche tout compteur negatif ; le sur-credit residuel desserre le plafond
     * au lieu de le durcir, et reste prefere a l'ancien defaut ou l'usage
     * n'etait JAMAIS rendu.
     *
     * @return un {@code Mono<Void>} qui se termine quand la restitution est faite
     */
    public Mono<Void> restituerUnUsage(String code) {
        String norme = normaliser(code);
        if (norme == null || norme.isBlank()) {
            return Mono.empty();
        }
        return codes.restituerUsageParCode(norme).then();
    }

    /* =====================================================================
       ACCUEIL (public)
       ===================================================================== */

    public Flux<PromoCodePublicResponse> publiquesAccueil() {
        return codes.affichablesALAccueil(LocalDateTime.now()).map(this::versPublic);
    }

    /* =====================================================================
       ADMINISTRATION
       ===================================================================== */

    public Flux<PromoCodeResponse> toutesPourAdmin() {
        return codes.tousRecentsDAbord().map(this::versAdmin);
    }

    public Mono<PromoCodeResponse> creerParAdmin(CreationPromoRequest d) {
        TypePromo type = lireType(d.type());
        verifierCoherence(type, d.valeur(), d.devise());
        verifierFenetre(d.debut(), d.fin());

        PromoCode c = new PromoCode();
        c.setCode(normaliser(d.code()));
        c.setPortee(PorteePromo.PLATEFORME);
        c.setType(type);
        c.setValeur(d.valeur());
        c.setMontantMin(d.montantMin() == null ? 0L : d.montantMin());
        c.setDebut(d.debut());
        c.setFin(d.fin());
        c.setActif(d.actif() == null || d.actif());
        c.setUsageMax(d.usageMax());
        c.setUsageCount(0L);
        c.setVisibleAccueil(d.visibleAccueil());
        // Un code PLATEFORME cree par l'admin est publie d'emblee.
        c.setStatut(StatutPromo.APPROUVE);
        c.setLibelle(d.libelle());
        c.setDescription(d.description());
        c.setDevise(type == TypePromo.FIXE ? d.devise() : null);
        c.preparerAvantEcriture();

        return codes.save(c)
                .map(this::versAdmin)
                .onErrorMap(DataIntegrityViolationException.class,
                        e -> RefusExplique.demandeInvalide("Ce code existe deja"));
    }

    public Mono<PromoCodeResponse> modifierParAdmin(UUID id, MajPromoRequest d) {
        return codes.findById(id)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(c -> {
                    verifierCoherence(c.getType(), d.valeur(), d.devise());
                    verifierFenetre(d.debut(), d.fin());
                    c.setValeur(d.valeur());
                    c.setMontantMin(d.montantMin() == null ? 0L : d.montantMin());
                    c.setDebut(d.debut());
                    c.setFin(d.fin());
                    if (d.actif() != null) {
                        c.setActif(d.actif());
                    }
                    c.setUsageMax(d.usageMax());
                    c.setVisibleAccueil(d.visibleAccueil());
                    c.setLibelle(d.libelle());
                    c.setDescription(d.description());
                    c.setDevise(c.getType() == TypePromo.FIXE ? d.devise() : null);
                    c.preparerAvantEcriture();
                    return codes.save(c);
                })
                .map(this::versAdmin);
    }

    public Mono<PromoCodeResponse> definirActif(UUID id, boolean actif) {
        return codes.findById(id)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(c -> {
                    c.setActif(actif);
                    c.preparerAvantEcriture();
                    return codes.save(c);
                })
                .map(this::versAdmin);
    }

    public Mono<Void> supprimerParAdmin(UUID id) {
        return codes.findById(id)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(codes::delete);
    }

    /* =====================================================================
       BOUTIQUE (demande -> approbation)
       ===================================================================== */

    /**
     * Une boutique propose un code pour sa vitrine. Nait au statut DEMANDE :
     * ni visible, ni utilisable tant que l'admin ne l'a pas approuve. La portee,
     * la boutique et le demandeur viennent du jeton, jamais du corps.
     */
    public Mono<PromoCodeResponse> proposerParBoutique(DemandeBoutiquePromoRequest d,
                                                       UUID boutiqueId, String demandePar) {
        TypePromo type = lireType(d.type());
        verifierCoherence(type, d.valeur(), d.devise());
        verifierFenetre(d.debut(), d.fin());

        PromoCode c = new PromoCode();
        c.setCode(normaliser(d.code()));
        c.setPortee(PorteePromo.BOUTIQUE);
        c.setBoutiqueId(boutiqueId);
        c.setType(type);
        c.setValeur(d.valeur());
        c.setMontantMin(d.montantMin() == null ? 0L : d.montantMin());
        c.setDebut(d.debut());
        c.setFin(d.fin());
        c.setActif(true);
        c.setUsageMax(d.usageMax());
        c.setUsageCount(0L);
        // Une promo de visibilite est faite pour etre vue une fois approuvee.
        c.setVisibleAccueil(true);
        c.setStatut(StatutPromo.DEMANDE);
        c.setDemandePar(demandePar);
        c.setLibelle(d.libelle());
        c.setDescription(d.description());
        c.setDevise(type == TypePromo.FIXE ? d.devise() : null);
        c.preparerAvantEcriture();

        return codes.save(c)
                .map(this::versAdmin)
                .onErrorMap(DataIntegrityViolationException.class,
                        e -> RefusExplique.demandeInvalide("Ce code existe deja"));
    }

    public Flux<PromoCodeResponse> mesDemandes(UUID boutiqueId) {
        return codes.boutiqueCodesRecents(boutiqueId).map(this::versAdmin);
    }

    /**
     * Annule une demande. On n'annule QUE sa propre demande, et seulement tant
     * qu'elle est en attente ; sinon 404 (et non 403 : une reference confirmee
     * s'enumere).
     */
    public Mono<Void> annulerDemande(UUID id, UUID boutiqueId) {
        return codes.findById(id)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .filter(c -> boutiqueId.equals(c.getBoutiqueId())
                        && c.getStatut() == StatutPromo.DEMANDE)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(codes::delete);
    }

    public Mono<PromoCodeResponse> approuver(UUID id) {
        return trancherDemande(id, StatutPromo.APPROUVE, null);
    }

    public Mono<PromoCodeResponse> refuser(UUID id, String motif) {
        return trancherDemande(id, StatutPromo.REFUSE, motif);
    }

    /** Approuve ou refuse une demande de BOUTIQUE en attente. */
    private Mono<PromoCodeResponse> trancherDemande(UUID id, StatutPromo vers, String motif) {
        return codes.findById(id)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(c -> {
                    // On ne tranche QUE des demandes de boutique en attente :
                    // un code plateforme nait deja APPROUVE, et re-trancher une
                    // decision deja prise n'a pas de sens.
                    if (c.getPortee() != PorteePromo.BOUTIQUE
                            || c.getStatut() != StatutPromo.DEMANDE) {
                        return Mono.error(RefusExplique.demandeInvalide(
                                "Cette demande n'est pas en attente de decision"));
                    }
                    c.setStatut(vers);
                    c.setMotifRefus(vers == StatutPromo.REFUSE ? motif : null);
                    c.preparerAvantEcriture();
                    return codes.save(c);
                })
                .map(this::versAdmin);
    }

    /* =====================================================================
       Garde-fous et mapping
       ===================================================================== */

    private TypePromo lireType(String valeur) {
        try {
            return TypePromo.depuis(valeur);
        } catch (IllegalArgumentException e) {
            throw RefusExplique.demandeInvalide("Type de code inconnu : " + valeur);
        }
    }

    private void verifierCoherence(TypePromo type, Long valeur, String devise) {
        if (type == TypePromo.POURCENT && (valeur == null || valeur < 1 || valeur > 100)) {
            throw RefusExplique.demandeInvalide("Un pourcentage va de 1 a 100");
        }
        if (type == TypePromo.FIXE && (devise == null || devise.isBlank())) {
            throw RefusExplique.demandeInvalide("Une remise en montant fixe doit preciser la devise");
        }
    }

    private void verifierFenetre(LocalDateTime debut, LocalDateTime fin) {
        if (debut != null && fin != null && !fin.isAfter(debut)) {
            throw RefusExplique.demandeInvalide("La fin de validite doit suivre le debut");
        }
    }

    private PromoCodeResponse versAdmin(PromoCode c) {
        return new PromoCodeResponse(
                c.getId(), c.getCode(), c.getPortee(), c.getBoutiqueId(), c.getType(),
                c.getValeur(), c.getMontantMin() == null ? 0L : c.getMontantMin(),
                c.getDebut(), c.getFin(), c.isActif(), c.getUsageMax(), c.getUsageCount(),
                c.isVisibleAccueil(), c.getStatut(), c.getMotifRefus(), c.getDemandePar(),
                c.getLibelle(), c.getDescription(), c.getDevise(),
                c.getCreatedAt(), c.getUpdatedAt());
    }

    private PromoCodePublicResponse versPublic(PromoCode c) {
        return new PromoCodePublicResponse(
                c.getCode(), c.getPortee(), c.getBoutiqueId(), c.getType(),
                c.getValeur(), c.getMontantMin() == null ? 0L : c.getMontantMin(),
                c.getDevise(), c.getLibelle(), c.getDescription());
    }
}
