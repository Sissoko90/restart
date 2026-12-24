package com.restart.market_service.service.impl;

import com.restart.market_service.dto.request.ReservationStockRequest;
import com.restart.market_service.dto.request.RestitutionStockRequest;
import com.restart.market_service.dto.response.LigneDecriteResponse;
import com.restart.market_service.dto.response.LigneReserveeResponse;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.MouvementStock;
import com.restart.market_service.entities.Produit;
import com.restart.market_service.entities.ProduitVariante;
import com.restart.market_service.enums.TypeMouvementStock;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.MouvementStockRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.repository.ProduitVarianteRepository;
import com.restart.market_service.security.PorteeDuCatalogue;
import com.restart.market_service.security.ResolveurDePortee;
import com.restart.market_service.service.IStockInterne;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * La reservation de stock, arbitree par la base.
 *
 * <h2>TOUT ou RIEN, par une transaction</h2>
 *
 * {@code @Transactional} et non une compensation a la main. Rendre une par une
 * les lignes deja reservees quand la suivante manque laisse une seconde
 * occasion d'echouer, et un echec a cet endroit retient du stock pour une
 * commande qui n'existera jamais — invisible, et impossible a retrouver sans
 * inventaire.
 *
 * <h2>La visibilite est verifiee ICI</h2>
 *
 * Par {@code parIdentifiantVisible}, qui applique {@code PorteeDuCatalogue} —
 * le detenteur unique de la regle. order-service transmet ce qu'il sait de
 * l'acheteur et ne conclut rien : un second endroit qui deciderait de la
 * visibilite finirait par oublier une condition, et un article reserve aux
 * professionnels deviendrait achetable par un particulier.
 *
 * <h2>L'ordre des lignes est impose</h2>
 *
 * Les lignes sont traitees dans l'ordre de leur identifiant de variante, et non
 * dans celui du panier. Deux acheteurs dont les paniers se recouvrent
 * verrouillent alors les memes lignes dans le MEME ordre : sans cela, l'un
 * prend A puis B et l'autre B puis A, et les deux attendent l'autre
 * indefiniment. PostgreSQL finit par tuer l'un des deux, mais le symptome est
 * un passage en caisse qui echoue au hasard sous la charge.
 */
@Service
public class StockInterneImpl implements IStockInterne {

    private static final Logger log = LoggerFactory.getLogger(StockInterneImpl.class);

    private final ProduitRepository produits;
    private final ProduitVarianteRepository variantes;
    private final MouvementStockRepository mouvements;
    private final BoutiqueRepository boutiques;
    private final ResolveurDePortee portees;

    public StockInterneImpl(ProduitRepository produits, ProduitVarianteRepository variantes,
                            MouvementStockRepository mouvements, BoutiqueRepository boutiques,
                            ResolveurDePortee portees) {
        this.produits = produits;
        this.variantes = variantes;
        this.mouvements = mouvements;
        this.boutiques = boutiques;
        this.portees = portees;
    }

    @Override
    @Transactional
    public Mono<List<LigneReserveeResponse>> reserver(ReservationStockRequest demande) {
        List<ReservationStockRequest.Ligne> ordonnees = demande.lignes().stream()
                .sorted(java.util.Comparator.comparing(ReservationStockRequest.Ligne::varianteId))
                .toList();

        // La portee est RESOLUE ICI, depuis le seul identifiant transmis.
        // L'appelant ne l'annonce pas : il suffirait sinon d'un appel forge pour
        // se declarer professionnel et acheter un article qui ne vous est pas
        // destine.
        return portees.pourLeCompte(demande.authUserId())
                .flatMap(portee -> Flux.fromIterable(ordonnees)
                        // concatMap et non flatMap : l'ordre de verrouillage
                        // doit etre tenu, donc les lignes sont traitees une a
                        // une. flatMap les lancerait en parallele et l'ordre
                        // impose plus haut ne servirait a rien.
                        .concatMap(ligne -> reserverUneLigne(portee, ligne))
                        .collectList())
                // LE GARDE-FOU DE TAILLE.
                //
                // Une reservation rend AUTANT de lignes qu'on lui en a
                // demande, ou elle echoue. Jamais moins.
                //
                // C'est une protection de forme, et non de cas : elle attrape
                // n'importe quel operateur qui laisserait tomber une ligne en
                // silence, y compris ceux qu'on ajoutera plus tard. Le defaut
                // du 2026-11-14 — un Mono vide avale par un flatMap — serait
                // mort ici meme sans le defaultIfEmpty qui le corrige a la
                // source.
                //
                // Deux filets valent mieux qu'un quand le cout d'un trou est
                // une commande a zero ligne, donc a zero franc, parfaitement
                // valide pour la base.
                .flatMap(reservees -> {
                    if (reservees.size() != ordonnees.size()) {
                        log.error("Reservation incoherente : {} ligne(s) rendues pour "
                                        + "{} demandees. Rien n'est conserve.",
                                reservees.size(), ordonnees.size());
                        return Mono.error(new IllegalStateException(
                                "Reservation incoherente : " + reservees.size() + " sur "
                                        + ordonnees.size()));
                    }
                    return Mono.just(reservees);
                })
                // L'ORIGINE DE LA LIVRAISON, posee sur chaque ligne.
                //
                // Un seul chargement groupe des boutiques distinctes (une
                // requete, pas une par ligne), apres que la reservation est
                // acquise et coherente. La position d'une boutique est stable ;
                // la lire ici ne rouvre aucune fenetre de prix. Une boutique
                // sans position laisse les coordonnees nulles, et order-service
                // retombe sur le forfait.
                .flatMap(this::poserLOrigine)
                // HISTORIQUE, best-effort et DETACHE de la transaction.
                //
                // L'ecriture est lancee par une souscription independante
                // (connexion distincte du pool R2DBC) : elle ne retarde pas la
                // reponse a order-service, ne participe pas au « tout ou rien »
                // de la reservation, et une panne d'historique ne fait jamais
                // echouer une vente. A ce point, `reservees` est deja valide et
                // coherent (la taille a ete verifiee juste au-dessus).
                .doOnNext(this::journaliserSorties);
    }

    /**
     * Pose la position de la boutique (origine de la livraison) sur chaque
     * ligne reservee.
     *
     * <p>Charge en UNE requete les boutiques distinctes du lot, puis recopie
     * chaque ligne avec la latitude/longitude de sa boutique. Une boutique
     * introuvable ou sans position laisse les coordonnees nulles : ce n'est pas
     * une erreur, c'est l'absence de geoloc, et order-service la traite comme un
     * repli sur le forfait.
     */
    private Mono<List<LigneReserveeResponse>> poserLOrigine(List<LigneReserveeResponse> reservees) {
        List<java.util.UUID> boutiqueIds = reservees.stream()
                .map(LigneReserveeResponse::boutiqueId)
                .distinct()
                .toList();
        return boutiques.findAllById(boutiqueIds)
                .collectMap(Boutique::getId, b -> b)
                .map(parId -> reservees.stream()
                        .map(l -> {
                            Boutique b = parId.get(l.boutiqueId());
                            Double lat = b == null ? null : b.getLatitude();
                            Double lng = b == null ? null : b.getLongitude();
                            return new LigneReserveeResponse(
                                    l.produitId(), l.varianteId(), l.boutiqueId(), l.pays(),
                                    l.nomProduit(), l.couleur(), l.taille(), l.sku(),
                                    l.prixUnitaire(), l.devise(), l.quantite(),
                                    l.sousPromotion(), l.prixReference(), l.canal(),
                                    lat, lng);
                        })
                        .toList());
    }

    /** Ecrit une sortie de stock par ligne reservee. Best-effort, jamais fatal. */
    private void journaliserSorties(List<LigneReserveeResponse> reservees) {
        Flux.fromIterable(reservees)
                .flatMap(l -> {
                    MouvementStock m = new MouvementStock();
                    m.setVarianteId(l.varianteId());
                    m.setProduitId(l.produitId());
                    m.setBoutiqueId(l.boutiqueId());
                    m.setType(TypeMouvementStock.RESERVATION);
                    m.setQuantite(-l.quantite());
                    return mouvements.save(m);
                })
                .onErrorResume(e -> {
                    log.warn("Historique de stock (reservation) non ecrit : {}", e.toString());
                    return Mono.empty();
                })
                .subscribe();
    }

    private Mono<LigneReserveeResponse> reserverUneLigne(
            PorteeDuCatalogue portee, ReservationStockRequest.Ligne ligne) {

        return produits.parIdentifiantVisible(ligne.produitId(), portee.administrateur(),
                        portee.boutiqueId(), portee.professionnel(), portee.pays())
                // Invisible pour cet acheteur : la meme reponse qu'un produit
                // inexistant. Distinguer les deux dirait a un particulier qu'un
                // article existe mais lui est interdit, ce qui est une fuite
                // d'information sur le catalogue professionnel.
                .switchIfEmpty(Mono.error(() -> MarketException.introuvable()))
                .flatMap(produit -> variantes.findById(ligne.varianteId())
                        .switchIfEmpty(Mono.error(() -> MarketException.introuvable()))
                        // La variante doit appartenir au produit annonce. Sans
                        // ce controle, un appelant reserverait le stock d'un
                        // article bon marche en citant un produit visible, et
                        // la ligne de commande porterait le nom du mauvais.
                        .flatMap(variante -> produit.getId().equals(variante.getProduitId())
                                ? prendreLeStock(portee, produit, variante, ligne.quantite())
                                : Mono.error(MarketException.introuvable())));
    }

    private Mono<LigneReserveeResponse> prendreLeStock(
            PorteeDuCatalogue portee, Produit produit, ProduitVariante variante, int quantite) {

        Tarif tarif = tarifer(portee, produit, variante, quantite);
        if (tarif.prixUnitaire() == null) {
            // Aucun prix applicable pour cet acheteur : soit sa quantite est
            // sous le minimum de gros et il n'a pas acces au detail (pro d'un
            // autre pays sur un article de gros), soit la variante ne lui est
            // pas offerte. On NE reserve aucun stock dans ce cas.
            return Mono.error(tarif.grosSousMini()
                    ? MarketException.quantiteMiniGros(variante.getId(), tarif.mini())
                    : MarketException.introuvable());
        }
        return variantes.reserver(variante.getId(), quantite)
                // defaultIfEmpty(0) : un UPDATE R2DBC qui ne touche AUCUNE ligne
                // emet un Mono VIDE, et non zero. Sans cette ligne, le flatMap
                // ci-dessous n'est jamais appele : la branche de refus est
                // sautee, la ligne disparait du resultat, et l'appel rend 200
                // avec une liste vide.
                //
                // Mesure du 2026-11-14 sur le service en marche : reserver 5
                // unites d'un article qui n'en a qu'une rendait « 200 [] » et
                // ne journalisait rien. L'appelant croyait avoir reserve.
                .defaultIfEmpty(0)
                .flatMap(lignesModifiees -> {
                    if (lignesModifiees == 0) {
                        // Stock insuffisant ou variante inactive. Ce n'est pas
                        // une panne : c'est la reponse. L'erreur fait annuler la
                        // transaction, donc rend les lignes deja prises.
                        log.info("Reservation refusee : variante {} indisponible pour {} unites",
                                variante.getId(), quantite);
                        return Mono.error(MarketException.stockInsuffisant(variante.getId()));
                    }
                    return Mono.just(instantane(produit, variante, quantite, tarif));
                });
    }

    /**
     * Le prix applicable a CET acheteur pour CETTE quantite — le seul endroit
     * qui en decide, pour la reservation comme pour l'affichage du panier.
     *
     * <ul>
     *   <li>un professionnel paie le prix de GROS si l'article lui est ouvert en
     *       gros, que la variante porte un prix de gros, et que la quantite
     *       atteint le minimum ;</li>
     *   <li>sinon, s'il a acces au DETAIL (article ouvert aux particuliers, dans
     *       son pays), il paie le prix de detail — un pro achete donc au detail
     *       chez lui quand il prend moins que le minimum de gros ;</li>
     *   <li>sinon, si seul le gros lui etait ouvert mais sous le minimum, aucun
     *       prix ne s'applique ({@code grosSousMini}) — la reservation refuse en
     *       409, l'affichage marque la ligne indisponible ;</li>
     *   <li>sinon rien ne s'applique (cas degenere : variante sans prix de gros
     *       sur un article de gros, achetee hors du pays).</li>
     * </ul>
     */
    private Tarif tarifer(PorteeDuCatalogue portee, Produit produit,
                          ProduitVariante variante, int quantite) {
        boolean grosEligible = portee.professionnel()
                && Boolean.TRUE.equals(produit.getAccessiblePro())
                && variante.getPrixGros() != null;
        boolean detailEligible = Boolean.TRUE.equals(produit.getAccessibleParticulier())
                && portee.pays() != null && portee.pays().equals(produit.getPays());
        int mini = variante.getQuantiteMiniGros() == null ? 1 : variante.getQuantiteMiniGros();

        if (grosEligible && quantite >= mini) {
            // Le GROS n'a pas de prix barre : pas de notion de promotion ici.
            return new Tarif(variante.getPrixGros(), false, mini, CANAL_GROS, false, null);
        }
        if (detailEligible) {
            // La promotion est un prix barre ACTIF au detail : l'ancien prix
            // existe et est strictement superieur au prix courant (la regle
            // meme du service). Le canal est le DETAIL.
            Long ancien = variante.getAncienPrix();
            boolean promo = ancien != null && variante.getPrix() != null
                    && ancien > variante.getPrix();
            return new Tarif(variante.getPrix(), false, mini, CANAL_DETAIL, promo,
                    promo ? ancien : null);
        }
        if (grosEligible) {
            return new Tarif(null, true, mini, CANAL_GROS, false, null);
        }
        return new Tarif(null, false, mini, CANAL_DETAIL, false, null);
    }

    /** Les deux canaux de vente, tels que transmis a order-service. */
    private static final String CANAL_DETAIL = "DETAIL";
    private static final String CANAL_GROS = "GROS";

    /**
     * Le prix applicable, et pourquoi il manque le cas echeant, plus le canal
     * (detail/gros) et l'etat de promotion au moment de l'achat.
     */
    private record Tarif(Long prixUnitaire, boolean grosSousMini, int mini,
                         String canal, boolean sousPromotion, Long prixReference) {
    }

    /**
     * L'instantane rendu a order-service.
     *
     * <p>Le prix vient de la VARIANTE et non du produit : c'est elle qui porte
     * le prix effectif d'une declinaison, et deux tailles peuvent ne pas couter
     * le meme prix. Le produit ne porte qu'un prix d'affichage.
     */
    private LigneReserveeResponse instantane(Produit produit, ProduitVariante variante,
                                             int quantite, Tarif tarif) {
        return new LigneReserveeResponse(
                produit.getId(),
                variante.getId(),
                produit.getBoutiqueId(),
                produit.getPays(),
                produit.getNom(),
                variante.getCouleur(),
                variante.getTaille(),
                variante.getSku(),
                // Le prix APPLIQUE (gros ou detail), decide par `tarifer`, et non
                // le prix brut de la variante : c'est ce montant que order-service
                // fige sur la ligne de commande.
                tarif.prixUnitaire(),
                produit.getDevise(),
                quantite,
                // Promo et canal, decides au MEME endroit que le prix : une seule
                // source pour « a quel tarif, par quel canal, avec quelle remise ».
                tarif.sousPromotion(),
                tarif.prixReference(),
                tarif.canal(),
                // La position de la boutique n'est pas connue ici (on n'a que le
                // produit et la variante) : elle est posee apres coup par
                // poserLOrigine, en un seul chargement groupe des boutiques.
                null,
                null);
    }

    /**
     * La description, sans ecriture ni transaction.
     *
     * <p>Pas de {@code @Transactional} : rien n'est ecrit, et une transaction
     * en lecture seule n'apporterait ici qu'une connexion retenue plus
     * longtemps.
     *
     * <p>Pas d'ordre impose sur les lignes non plus : aucun verrou n'est pris,
     * donc aucun interblocage possible. {@code flatMap} plutot que
     * {@code concatMap} : les lignes sont lues en parallele, ce qui divise le
     * temps d'affichage d'un panier de dix articles.
     */
    @Override
    public Mono<List<LigneDecriteResponse>> decrire(ReservationStockRequest demande) {
        return portees.pourLeCompte(demande.authUserId())
                .flatMap(portee -> Flux.fromIterable(demande.lignes())
                        .flatMap(ligne -> decrireUneLigne(portee, ligne))
                        .collectList());
    }

    private Mono<LigneDecriteResponse> decrireUneLigne(
            PorteeDuCatalogue portee, ReservationStockRequest.Ligne ligne) {

        return produits.parIdentifiantVisible(ligne.produitId(), portee.administrateur(),
                        portee.boutiqueId(), portee.professionnel(), portee.pays())
                .flatMap(produit -> variantes.findById(ligne.varianteId())
                        .filter(variante -> produit.getId().equals(variante.getProduitId()))
                        .map(variante -> decrite(portee, produit, variante, ligne.quantite())))
                // Invisible, inexistant, ou variante d'un autre produit : la
                // ligne est rendue INDISPONIBLE et non omise. Omettre ferait
                // disparaitre une ligne du panier sans explication, et
                // l'acheteur chercherait ce qu'il avait mis.
                .switchIfEmpty(Mono.fromSupplier(() -> new LigneDecriteResponse(
                        ligne.produitId(), ligne.varianteId(), null, null, null,
                        null, null, null, null, null, ligne.quantite(),
                        false, "Article indisponible")));
    }

    private LigneDecriteResponse decrite(PorteeDuCatalogue portee, Produit produit,
                                         ProduitVariante variante, int quantiteDemandee) {
        Tarif tarif = tarifer(portee, produit, variante, quantiteDemandee);
        boolean actif = Boolean.TRUE.equals(variante.getActif());
        int stock = variante.getStock() == null ? 0 : variante.getStock();
        boolean assez = stock >= quantiteDemandee;

        String motif = null;
        boolean disponible;
        if (tarif.prixUnitaire() == null) {
            // Aucun prix applicable : quantite sous le minimum de gros (sans
            // acces au detail), ou variante non offerte a cet acheteur.
            disponible = false;
            motif = tarif.grosSousMini()
                    ? "Quantite minimale de gros non atteinte (" + tarif.mini() + ")"
                    : "Article indisponible";
        } else if (!actif) {
            disponible = false;
            motif = "Declinaison desactivee par la boutique";
        } else if (!assez) {
            // Le stock EXACT n'est pas rendu, et c'est delibere : il renseigne
            // un concurrent sur le volume de ventes d'une boutique. « Il n'en
            // reste pas assez » suffit a l'acheteur pour reduire sa quantite.
            disponible = false;
            motif = "Quantite demandee superieure au stock disponible";
        } else {
            disponible = true;
        }

        // Prix de reference quand aucun n'est applicable : le detail, a titre
        // indicatif — la ligne est de toute facon marquee indisponible.
        long prixAffiche = tarif.prixUnitaire() != null ? tarif.prixUnitaire() : variante.getPrix();

        return new LigneDecriteResponse(
                produit.getId(), variante.getId(), produit.getBoutiqueId(),
                produit.getPays(), produit.getNom(), variante.getCouleur(),
                variante.getTaille(), variante.getSku(), prixAffiche,
                produit.getDevise(), quantiteDemandee, disponible, motif);
    }

    @Override
    public Mono<com.restart.market_service.dto.response.PorteeDuCompteResponse>
            porteeDuCompte(String authUserId) {
        return portees.pourLeCompte(authUserId)
                .map(portee -> new com.restart.market_service.dto.response
                        .PorteeDuCompteResponse(
                        portee.boutiqueId(), portee.professionnel(), portee.pays()));
    }

    @Override
    public Mono<com.restart.market_service.dto.response.BoutiquePickupResponse>
            collecteDeBoutique(java.util.UUID boutiqueId) {
        return boutiques.findById(boutiqueId)
                .switchIfEmpty(Mono.error(MarketException::introuvable))
                .map(b -> new com.restart.market_service.dto.response.BoutiquePickupResponse(
                        b.getId().toString(), b.getPays(), b.getVille(),
                        b.getAdresse(), b.getLatitude(), b.getLongitude()));
    }

    @Override
    @Transactional
    public Mono<Integer> rendre(RestitutionStockRequest demande) {
        // Meme ordre impose que pour la reservation : une restitution et une
        // reservation simultanees sur les memes articles se verrouillent
        // mutuellement si elles les prennent en sens inverse.
        return Flux.fromIterable(demande.lignes().stream()
                        .sorted(java.util.Comparator.comparing(
                                RestitutionStockRequest.Ligne::varianteId))
                        .toList())
                // Meme piege qu'a la reservation : un UPDATE qui ne touche
                // aucune ligne emet un Mono VIDE. Ici la consequence serait un
                // total sous-estime, donc un journal qui affirme avoir rendu
                // moins qu'il n'a rendu.
                .concatMap(ligne -> variantes.rendre(ligne.varianteId(), ligne.quantite())
                        .defaultIfEmpty(0))
                .reduce(0, Integer::sum)
                .doOnNext(rendues -> log.info("Stock rendu sur {} ligne(s)", rendues))
                // Historique best-effort et detache, comme a la reservation.
                .doOnNext(rendues -> journaliserEntrees(demande.lignes()));
    }

    /** Ecrit une entree de stock par ligne rendue. Best-effort, jamais fatal. */
    private void journaliserEntrees(List<RestitutionStockRequest.Ligne> lignes) {
        Flux.fromIterable(lignes)
                .flatMap(l -> {
                    MouvementStock m = new MouvementStock();
                    m.setVarianteId(l.varianteId());
                    m.setType(TypeMouvementStock.RESTITUTION);
                    m.setQuantite(l.quantite());
                    return mouvements.save(m);
                })
                .onErrorResume(e -> {
                    log.warn("Historique de stock (restitution) non ecrit : {}", e.toString());
                    return Mono.empty();
                })
                .subscribe();
    }
}
