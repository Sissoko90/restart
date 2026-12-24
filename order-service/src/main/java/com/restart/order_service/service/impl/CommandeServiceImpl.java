package com.restart.order_service.service.impl;

import com.restart.order_service.client.ClientGeo;
import com.restart.order_service.client.ClientMarketStock;
import com.restart.order_service.client.ClientPaiement;
import com.restart.order_service.dto.request.PassageEnCaisseRequest;
import com.restart.order_service.dto.response.CommandeResponse;
import com.restart.order_service.dto.response.InitiationPaiementResponse;
import com.restart.order_service.dto.response.LigneCommandeResponse;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.CommandeLigne;
import com.restart.order_service.entities.Panier;
import com.restart.order_service.entities.PanierLigne;
import com.restart.order_service.entities.PromoCode;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.enums.StatutPanier;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.exception.RefusExplique;
import com.restart.order_service.metrics.OrderMetrics;
import com.restart.order_service.repository.CommandeLigneRepository;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.PanierLigneRepository;
import com.restart.order_service.repository.PanierRepository;
import com.restart.order_service.security.PorteeDeLAcheteur;
import com.restart.order_service.service.ICommandeService;
import com.restart.order_service.service.MachineDeCommande;
import com.restart.order_service.service.ServiceDePromo;
import com.restart.order_service.util.CalculDesMontants;
import com.restart.order_service.util.NumeroDeCommande;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Le passage en caisse, et la vie d'une commande.
 *
 * <h2>L'ORDRE DES OPERATIONS, et pourquoi il est celui-la</h2>
 *
 * <ol>
 *   <li>le pays de l'acheteur est resolu. S'il est inconnu, on REFUSE : le pays
 *       est inscrit sur la commande et sert au controle de visibilite ;</li>
 *   <li>le stock est reserve chez market-service, en tout ou rien ;</li>
 *   <li>les commandes sont ecrites, une par boutique ;</li>
 *   <li>le panier est marque converti.</li>
 * </ol>
 *
 * <h2>LA LIMITE CONNUE : deux bases, pas de transaction commune</h2>
 *
 * La reservation vit chez market-service, la commande ici. Si l'etape 3 echoue
 * apres une reservation reussie, le stock est rendu par COMPENSATION — un
 * appel explicite a {@code rendre}.
 *
 * <p>Si cette compensation echoue a son tour, du stock reste retenu sans
 * commande : invisible, et introuvable sans inventaire. Ce trou n'est pas
 * cache, il est MESURE — {@code OrderMetrics#compensationEchouee()} le compte,
 * une alerte le surveille, et le detail des lignes est journalise pour pouvoir
 * rendre le stock a la main.
 *
 * <p>Le fermer completement demanderait une reservation IDEMPOTENTE, portant
 * l'identifiant de la commande, que market-service pourrait rejouer sans
 * double effet. C'est la bonne suite ; ce n'est pas fait, et le dire vaut mieux
 * que le laisser croire.
 */
@Service
public class CommandeServiceImpl implements ICommandeService {

    private static final Logger log = LoggerFactory.getLogger(CommandeServiceImpl.class);

    private final CommandeRepository commandes;
    private final CommandeLigneRepository lignesDeCommande;
    private final PanierRepository paniers;
    private final PanierLigneRepository lignesDePanier;
    private final ClientMarketStock stock;
    private final ClientGeo geo;
    private final ClientPaiement paiements;
    private final MachineDeCommande machine;
    private final EmetteurCommandePayee emetteurCommandePayee;
    private final OrderMetrics metriques;
    private final ServiceDePromo promos;
    private final BigDecimal tauxDeCommission;
    private final long delaiDePaiementMinutes;

    public CommandeServiceImpl(
            CommandeRepository commandes,
            CommandeLigneRepository lignesDeCommande,
            PanierRepository paniers,
            PanierLigneRepository lignesDePanier,
            ClientMarketStock stock,
            ClientGeo geo,
            ClientPaiement paiements,
            MachineDeCommande machine,
            EmetteurCommandePayee emetteurCommandePayee,
            OrderMetrics metriques,
            ServiceDePromo promos,
            @Value("${order.commission.taux-pourcent:5.00}") BigDecimal tauxDeCommission,
            @Value("${order.paiement.delai-minutes:30}") long delaiDePaiementMinutes) {
        this.commandes = commandes;
        this.lignesDeCommande = lignesDeCommande;
        this.paniers = paniers;
        this.lignesDePanier = lignesDePanier;
        this.stock = stock;
        this.geo = geo;
        this.paiements = paiements;
        this.machine = machine;
        this.emetteurCommandePayee = emetteurCommandePayee;
        this.metriques = metriques;
        this.promos = promos;
        this.tauxDeCommission = tauxDeCommission;
        this.delaiDePaiementMinutes = delaiDePaiementMinutes;
    }

    @Override
    public Mono<List<CommandeResponse>> passerCommande(PorteeDeLAcheteur portee,
                                                        PassageEnCaisseRequest livraison) {
        // Le pays d'abord, avant toute reservation : refuser ici ne coute rien,
        // refuser apres avoir reserve obligerait a compenser.
        if (!portee.paysConnu()) {
            return Mono.error(OrderException.paysInconnu());
        }

        long debut = System.nanoTime();

        return paniers.ouvertDe(portee.authUserId())
                .switchIfEmpty(Mono.error(() -> new RefusExplique(HttpStatus.BAD_REQUEST,
                        "Aucun panier ouvert")))
                // LE PANIER EST FERME ATOMIQUEMENT ICI, AU DEPART, et non apres
                // la reservation. Deux POST /orders/commandes concurrents lisent
                // le meme panier OUVERT ; sans ce verrou pose d'emblee, les deux
                // reservaient le stock et creaient chacun leur jeu de commandes,
                // avec deux usages du code promo pour un seul panier. L'UPDATE
                // conditionnel (WHERE statut = 'OUVERT') ne peut reussir qu'une
                // fois : le second passage recoit zero ligne et est refuse.
                .flatMap(panier -> paniers.marquerEnTraitement(panier.getId())
                        .flatMap(verrouille -> {
                            if (verrouille == 0) {
                                // Un autre passage en caisse a deja pris ce
                                // panier. 409 : la demande est bien formee, c'est
                                // l'etat qui s'y oppose. On NE rouvre PAS — ce
                                // n'est pas nous qui l'avons ferme.
                                return Mono.<List<CommandeResponse>>error(
                                        RefusExplique.etatIncompatible(
                                                "Ce panier est deja en cours de traitement"));
                            }
                            return lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId())
                                    .collectList()
                                    .flatMap(lignes -> lignes.isEmpty()
                                            ? Mono.<List<CommandeResponse>>error(
                                                    new RefusExplique(HttpStatus.BAD_REQUEST,
                                                            "Le panier est vide"))
                                            : reserverPuisEcrire(portee, panier, lignes, livraison))
                                    // COMPENSATION DU VERROU : tout echec
                                    // posterieur au verrouillage (panier vide,
                                    // reservation, ecriture, refus d'achat chez
                                    // soi) doit RAMENER le panier a OUVERT, sinon
                                    // il reste bloque en EN_COURS pour toujours.
                                    .onErrorResume(erreur -> rouvrirLePanier(panier)
                                            .then(Mono.error(erreur)));
                        }))
                // Le refus de stock est compte ici et non dans le client : le
                // client sert aussi l'affichage du panier, ou un article epuise
                // n'est pas un refus de caisse. C'est le CHEMIN qui donne son
                // sens a la mesure, pas le code HTTP.
                //
                // On EXCLUT les RefusExplique : le refus de stock est un
                // OrderException « nu » (OrderException.stockIndisponible), tandis
                // qu'un RefusExplique 409 ici decrit la DEMANDE — p. ex. « panier
                // deja en cours de traitement ». Les confondre gonflerait la
                // metrique de rupture de stock d'evenements qui n'en sont pas.
                .doOnError(erreur -> {
                    if (erreur instanceof OrderException refus
                            && !(erreur instanceof RefusExplique)
                            && refus.getStatusCode().value() == 409) {
                        metriques.refusDeStock();
                    }
                })
                // doFinally et non doOnSuccess : un passage en caisse qui
                // ECHOUE est celui qui dure le plus longtemps, et l'exclure de
                // la mesure cacherait precisement ce qu'on veut voir.
                .doFinally(signal -> metriques.dureeDeLaCaisse().record(
                        System.nanoTime() - debut, java.util.concurrent.TimeUnit.NANOSECONDS));
    }

    private Mono<List<CommandeResponse>> reserverPuisEcrire(
            PorteeDeLAcheteur portee, Panier panier, List<PanierLigne> lignes,
            PassageEnCaisseRequest livraison) {

        ClientMarketStock.ReservationDeStock demande = new ClientMarketStock.ReservationDeStock(
                portee.authUserId(),
                lignes.stream()
                        .map(l -> new ClientMarketStock.ReservationDeStock.Ligne(
                                l.getProduitId(), l.getVarianteId(), l.getQuantite()))
                        .toList());

        return stock.reserver(demande)
                .flatMap(reservees -> ecrireLesCommandes(portee, panier, reservees, livraison)
                        // La COMPENSATION. Elle ne s'applique qu'a un echec
                        // POSTERIEUR a la reservation : une reservation refusee
                        // n'a rien pris, et rendre du stock jamais pris le
                        // creerait.
                        .onErrorResume(erreur -> compenser(reservees, erreur)));
    }

    /**
     * Rend le stock reserve apres un echec d'ecriture, puis propage l'erreur.
     *
     * <p>L'erreur d'origine est TOUJOURS propagee, meme si la compensation
     * reussit : l'acheteur n'a pas de commande, et lui rendre un succes serait
     * un mensonge.
     */
    private <T> Mono<T> compenser(List<ClientMarketStock.LigneReservee> reservees,
                                  Throwable erreurDOrigine) {
        ClientMarketStock.RestitutionDeStock restitution =
                new ClientMarketStock.RestitutionDeStock(reservees.stream()
                        .map(r -> new ClientMarketStock.LigneARendre(
                                r.varianteId(), r.quantite()))
                        .toList());

        log.error("Ecriture de commande echouee apres reservation ({}) : compensation "
                + "de {} ligne(s)", erreurDOrigine.getClass().getSimpleName(), reservees.size());

        return stock.rendre(restitution)
                .doOnNext(rendues -> log.warn("Compensation reussie : {} ligne(s) rendues",
                        rendues))
                .onErrorResume(echecDeCompensation -> {
                    // LE TROU EST ICI, et il est mesure. Le detail des lignes
                    // est journalise pour pouvoir rendre le stock a la main :
                    // sans lui, il n'existe aucun moyen de savoir quoi
                    // rendre.
                    metriques.compensationEchouee();
                    log.error("COMPENSATION ECHOUEE ({}) : du stock reste retenu sans "
                                    + "commande. Lignes a rendre manuellement : {}",
                            echecDeCompensation.getClass().getSimpleName(),
                            restitution.lignes());
                    return Mono.just(0);
                })
                .then(Mono.error(erreurDOrigine));
    }

    /**
     * Ecrit une commande par boutique.
     *
     * <p>Le regroupement se fait sur la boutique rendue par market-service, et
     * non sur une boutique que le client aurait annoncee : c'est market-service
     * qui sait a qui appartient un article.
     */
    private Mono<List<CommandeResponse>> ecrireLesCommandes(
            PorteeDeLAcheteur portee, Panier panier,
            List<ClientMarketStock.LigneReservee> reservees,
            PassageEnCaisseRequest livraison) {

        // LinkedHashMap : l'ordre des boutiques est stable, ce dont depend la
        // repartition de la remise (la derniere commande absorbe l'arrondi).
        LinkedHashMap<UUID, List<ClientMarketStock.LigneReservee>> parBoutique = reservees.stream()
                .collect(Collectors.groupingBy(ClientMarketStock.LigneReservee::boutiqueId,
                        LinkedHashMap::new, Collectors.toList()));

        // UN VENDEUR N'ACHETE PAS CHEZ LUI. La portee porte la boutique du
        // demandeur (ou nul s'il n'en a pas) ; si l'une des commandes du panier
        // vise sa propre boutique, on refuse. Cote serveur c'est la SEULE
        // barriere : le frontend la pose deja, mais un appel direct a la
        // passerelle la contournerait et laisserait un vendeur gonfler ses
        // ventes ou detourner une promo sur son propre catalogue. Refus clair
        // (400), jamais une 500. Un acheteur sans boutique n'est pas concerne.
        // La reservation deja faite sera rendue par la compensation en amont
        // (reserverPuisEcrire -> compenser), ce refus etant un echec posterieur
        // a la reservation comme un autre.
        if (portee.boutiqueId() != null && parBoutique.containsKey(portee.boutiqueId())) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Vous ne pouvez pas commander les articles de votre propre boutique"));
        }

        LinkedHashMap<UUID, Long> montantParBoutique = new LinkedHashMap<>();
        Map<UUID, String> deviseParBoutique = new java.util.HashMap<>();
        parBoutique.forEach((boutique, ls) -> {
            montantParBoutique.put(boutique,
                    ls.stream().mapToLong(r -> r.prixUnitaire() * r.quantite()).sum());
            // Toutes les lignes d'une commande partagent la boutique, donc la
            // devise : la premiere suffit (cf. commande.setDevise plus bas).
            deviseParBoutique.put(boutique, ls.get(0).devise());
        });
        long total = montantParBoutique.values().stream().mapToLong(Long::longValue).sum();

        return resoudreRemise(panier, montantParBoutique, deviseParBoutique, total)
                .flatMap(plan -> {
                    // Les commandes de CE passage partagent un passage_id : il
                    // permet de ne restituer l'usage promo qu'a l'annulation de
                    // la DERNIERE d'entre elles (voir restituerSiDernier), alors
                    // qu'un seul usage a ete consomme pour tout le passage.
                    UUID passage = UUID.randomUUID();
                    return Flux.fromIterable(parBoutique.entrySet())
                            // concatMap : les commandes sont ecrites une a une. En
                            // parallele, deux insertions pourraient tirer le meme
                            // numero, et le second echouerait sur la contrainte
                            // d'unicite.
                            .concatMap(entree -> ecrireUneCommande(portee, entree.getKey(),
                                    entree.getValue(), livraison, plan.code(),
                                    plan.parts().getOrDefault(entree.getKey(), 0L), passage))
                            .collectList()
                            .flatMap(ecrites -> fermerLePanier(panier).thenReturn(ecrites))
                            // RESTITUTION DE L'USAGE PROMO. resoudreRemise a deja
                            // consomme un usage (honorerUnUsage) ; si l'ecriture des
                            // commandes echoue ensuite, cet usage est debite pour une
                            // commande qui n'existe pas. On le rend, puis on propage
                            // l'erreur (la restitution du stock reste faite plus haut
                            // par compenser). Rien a rendre si aucun code.
                            .onErrorResume(erreur -> restituerLeCode(plan.code())
                                    .then(Mono.error(erreur)));
                });
    }

    /** Le code promo retenu et sa repartition par boutique ; vide si aucun code. */
    private record PlanDeRemise(PromoCode code, Map<UUID, Long> parts) {
    }

    /**
     * Valide le code du panier contre les montants REELS reserves, consomme UN
     * usage (atomique), et repartit la remise. Aucun code → plan vide. Un code
     * devenu invalide entre l'affichage et ici FAIT ECHOUER le passage en caisse,
     * avec un motif lisible : mieux vaut un refus clair qu'un prix silencieusement
     * different de celui annonce.
     */
    private Mono<PlanDeRemise> resoudreRemise(Panier panier,
                                              LinkedHashMap<UUID, Long> montantParBoutique,
                                              Map<UUID, String> deviseParBoutique,
                                              long total) {
        if (panier.getCodePromo() == null) {
            return Mono.just(new PlanDeRemise(null, Map.of()));
        }
        return promos.evaluer(panier.getCodePromo(), montantParBoutique, deviseParBoutique, total)
                .flatMap(eval -> promos.honorerUnUsage(eval.code())
                        .thenReturn(new PlanDeRemise(eval.code(),
                                promos.repartir(eval.code(), eval.remise(), montantParBoutique))));
    }

    private Mono<CommandeResponse> ecrireUneCommande(
            PorteeDeLAcheteur portee, UUID boutiqueId,
            List<ClientMarketStock.LigneReservee> reservees,
            PassageEnCaisseRequest livraison,
            PromoCode code, long remisePart, UUID passageId) {

        long montantArticles = reservees.stream()
                .mapToLong(r -> r.prixUnitaire() * r.quantite())
                .sum();

        var decomposition = CalculDesMontants.decomposer(montantArticles, tauxDeCommission);

        // LE FRAIS DE LIVRAISON, resolu AVANT d'ecrire la commande : il en fait
        // partie, et un frais incalculable (hors zone, livraison
        // transfrontaliere, geo indisponible sans repli) doit EMPECHER la
        // commande, jamais la laisser naitre a zero.
        return fraisDeLivraison(reservees, livraison, portee).flatMap(fp -> {

        Commande commande = new Commande();
        commande.setNumero(NumeroDeCommande.nouveau());
        commande.setAuthUserId(portee.authUserId());
        commande.setBoutiqueId(boutiqueId);
        // Relie cette commande aux autres du meme passage en caisse (restitution
        // de l'usage promo au dernier ; voir restituerSiDernier).
        commande.setPassageId(passageId);
        // Le pays de la COMMANDE est celui de l'acheteur, et non celui du
        // produit : c'est lui qui determinera la livraison et la fiscalite.
        commande.setPays(portee.pays());
        commande.setStatut(StatutCommande.A_PAYER);
        // DECOMPOSITION BRUTE, intacte (articles = commission + du). La remise
        // est figee A PART, sans la toucher : voir la javadoc de Commande.
        commande.setMontantArticles(decomposition.montantArticles());
        commande.setCommissionTauxPourcent(tauxDeCommission);
        commande.setCommissionMontant(decomposition.commission());
        commande.setMontantDuALaBoutique(decomposition.duALaBoutique());
        // La remise du code promo, figee pour cette commande. On ne pose le
        // code et la source QUE si une remise s'applique reellement ici : une
        // commande sans part de remise n'a rien a declarer (et la contrainte
        // commande_remise_tracee l'exige).
        if (code != null && remisePart > 0) {
            commande.setCodePromo(code.getCode());
            commande.setMontantRemise(remisePart);
            commande.setRemiseSource(code.getPortee().name());
        }
        // La devise vient du produit, et non d'un defaut : deux boutiques de
        // pays differents ne vendent pas dans la meme monnaie. Toutes les
        // lignes d'une commande partagent la boutique, donc la devise.
        commande.setDevise(reservees.get(0).devise());
        // Le frais de livraison, fige sur la commande (voir fraisDeLivraison).
        commande.setFraisLivraison(fp.montant());
        // Le POINT retenu, fige lui aussi (V8) : delivery-service l'acheminera.
        commande.setLivraisonLatitude(fp.point().lat());
        commande.setLivraisonLongitude(fp.point().lng());
        commande.setAPayerJusquAu(
                LocalDateTime.now().plusMinutes(delaiDePaiementMinutes));

        // L'ADRESSE EST COPIEE, PAS REFERENCEE.
        //
        // Un panier de trois boutiques produit trois commandes, et les trois
        // portent la MEME adresse : c'est un seul colis a trois expediteurs,
        // du point de vue de l'acheteur. Les trois en gardent chacune sa
        // copie, parce que chacune vit ensuite sa vie — expediee, livree,
        // retournee — et qu'une jointure vers une adresse partagee les
        // ferait toutes mentir le jour ou l'une est corrigee.
        commande.setLivraisonDestinataire(livraison.destinataire().trim());
        commande.setLivraisonTelephone(livraison.telephone().trim());
        commande.setLivraisonAdresse(livraison.adresse().trim());
        commande.setLivraisonVille(livraison.ville().trim());
        commande.setLivraisonCodePostal(vide(livraison.codePostal()));
        // Le pays de DESTINATION. A defaut, celui de l'acheteur : c'est le cas
        // de loin le plus frequent, et le deviner autrement n'aurait aucun
        // fondement.
        commande.setLivraisonPays(livraison.pays() == null || livraison.pays().isBlank()
                ? portee.pays()
                : livraison.pays());
        commande.setLivraisonInstructions(vide(livraison.instructions()));

        commande.preparerAvantEcriture();

        return commandes.save(commande)
                .flatMap(ecrite -> ecrireLesLignes(ecrite.getId(), reservees)
                        .then(machine.inscrireLaCreation(ecrite.getId(), portee.authUserId()))
                        .then(Mono.fromCallable(() -> {
                            metriques.commandeCreee();
                            // `false` : LA COMMISSION EST MASQUEE A L'ACHETEUR.
                            //
                            // Ce `true` etait une FUITE. Le passage en caisse
                            // est le chemin de l'acheteur, et tous les autres
                            // chemins acheteur passent bien `false` :
                            // mesCommandes, detail, annulation. Celui-ci, non.
                            //
                            // Mesure sur le service en marche : la reponse de
                            // POST /orders/commandes portait
                            // `commissionMontant: 750` sur une commande de
                            // 15 000 F — soit le taux de Sankadi, 5 %, rendu
                            // lisible a l'acheteur au moment precis ou il
                            // commande.
                            //
                            // Ce que Sankadi prend sur une vente est une
                            // affaire entre Sankadi et la boutique. La javadoc
                            // de CommandeResponse le dit depuis le debut ; un
                            // seul appel sur six l'ignorait.
                            return rendreDepuisLesReservees(ecrite, reservees, false);
                        })));
        });
    }

    /**
     * Resout le frais de livraison d'UNE commande (une boutique), ou refuse.
     *
     * <h3>La regle centrale : jamais zero par defaut sur le chemin de l'argent</h3>
     *
     * <ul>
     *   <li>Pas de point de livraison -> REFUS : sans coordonnees, on ne peut
     *       pas savoir si l'adresse est couverte, et une personne hors zone ne
     *       doit pouvoir ni commander ni payer.</li>
     *   <li>Livraison d'un pays a un autre (pays de la boutique != pays de
     *       destination) -> REFUS pour l'instant : les frais, la logistique et
     *       les delais y different, c'est une fonctionnalite a venir
     *       ({@link #livraisonTransfrontaliere}). La regle de visibilite reste
     *       entiere : un compte simple ne voit que son pays, un pro beneficie du
     *       multi-pays a l'affichage ; mais la LIVRAISON inter-pays attend cette
     *       feature.</li>
     *   <li>Hors de toute zone couverte -> REFUS (ni commande, ni paiement).</li>
     *   <li>Geo indisponible et rien en cache -> REFUS propre (reessayez), via
     *       {@link ClientGeo}. Jamais zero.</li>
     *   <li>Sinon -> le frais calcule, en unite entiere.</li>
     * </ul>
     *
     * <p>L'origine (position de la boutique) voyage sur la reponse de
     * reservation : pas de second appel. Nulle quand la boutique ne s'est pas
     * geolocalisee -> geo retombe sur le forfait de la zone.
     */
    /** Le point effectivement tarifé : pays + coordonnées de destination. */
    private record PointLivraison(String pays, double lat, double lng) {
    }

    /**
     * Le frais ET le point retenu. Le point etait resolu pour tarifer puis jete ;
     * delivery-service en a besoin, on le remonte donc au site d'ecriture de la
     * commande pour l'y figer (V8). Le calcul et les refus sont inchanges.
     */
    private record FraisEtPoint(long montant, PointLivraison point) {
    }

    private Mono<FraisEtPoint> fraisDeLivraison(List<ClientMarketStock.LigneReservee> reservees,
                                        PassageEnCaisseRequest livraison,
                                        PorteeDeLAcheteur portee) {
        return pointDeLivraison(livraison, portee).flatMap(pt -> {
            // Pays de la BOUTIQUE (origine), porte par chaque ligne reservee.
            String paysBoutique = reservees.get(0).pays();

            // LIVRAISON TRANSFRONTALIERE : detectee, refusee proprement pour
            // l'instant. Point d'extension de la future feature.
            if (paysBoutique != null && pt.pays() != null
                    && !paysBoutique.equalsIgnoreCase(pt.pays())) {
                return livraisonTransfrontaliere(paysBoutique, pt.pays());
            }

            Double origineLat = reservees.get(0).boutiqueLat();
            Double origineLng = reservees.get(0).boutiqueLng();
            String deviseCommande = reservees.get(0).devise();

            return geo.frais(pt.pays(), pt.lat(), pt.lng(), origineLat, origineLng)
                    .flatMap(frais -> {
                        if (!frais.desservi()) {
                            // Hors zone : ni commande, ni paiement.
                            return Mono.error(RefusExplique.demandeInvalide(
                                    "Cette adresse n'est pas dans une zone de livraison "
                                            + "couverte pour le moment"));
                        }
                        // DEVISE : le frais s'ajoute au montant de la commande ;
                        // additionner deux devises donnerait un total faux. On
                        // refuse une divergence AVEREE (frais dans une autre devise
                        // que la commande). Un frais sans devise est traite comme
                        // la devise de la commande (pays mono-devise : XOF).
                        String deviseFrais = frais.devise();
                        if (deviseFrais != null && !deviseFrais.isBlank()
                                && deviseCommande != null && !deviseCommande.isBlank()
                                && !deviseFrais.equalsIgnoreCase(deviseCommande)) {
                            return Mono.error(RefusExplique.demandeInvalide(
                                    "La devise du frais de livraison (" + deviseFrais + ") ne "
                                            + "correspond pas a celle de la commande ("
                                            + deviseCommande + ")"));
                        }
                        return Mono.just(new FraisEtPoint(frais.montant(), pt));
                    });
        });
    }

    /**
     * Le point de livraison a tarifer. Quand un {@code adresseId} du carnet est
     * fourni, on prend le point d'AUTORITE de cette adresse (chargee chez geo,
     * verifiee comme appartenant a l'acheteur) : le client ne peut pas poser un
     * point avantageux different de l'adresse livree. Repli souple sur les
     * coordonnees du corps si l'adresse est absente, sans point GPS, ou si geo
     * est indisponible — jamais plus permissif qu'avant.
     */
    private Mono<PointLivraison> pointDeLivraison(PassageEnCaisseRequest livraison,
                                                  PorteeDeLAcheteur portee) {
        String paysCorps = livraison.pays() == null || livraison.pays().isBlank()
                ? portee.pays()
                : livraison.pays();

        if (livraison.adresseId() != null && !livraison.adresseId().isBlank()) {
            return geo.adresse(livraison.adresseId(), portee.authUserId())
                    .flatMap(a -> {
                        if (a.latitude() != null && a.longitude() != null) {
                            String pays = a.paysCode() != null && !a.paysCode().isBlank()
                                    ? a.paysCode() : paysCorps;
                            return Mono.just(new PointLivraison(pays, a.latitude(), a.longitude()));
                        }
                        // L'adresse du carnet existe mais n'a pas de point GPS :
                        // on REFUSE plutot que de retomber sur un point librement
                        // pose dans le corps. Sinon le controle du point tarife se
                        // contourne en nommant une adresse sans point.
                        return Mono.<PointLivraison>error(RefusExplique.demandeInvalide(
                                "L'adresse de livraison choisie n'a pas de point sur la "
                                        + "carte. Ouvrez-la et posez son point avant de commander."));
                    })
                    // Vide = PANNE geo uniquement (un 4xx est propage comme refus
                    // par ClientGeo) : repli souple sur le corps, jamais plus
                    // permissif qu'une adresse saisie a la volee.
                    .switchIfEmpty(Mono.defer(() -> pointDepuisCorps(livraison, paysCorps)));
        }
        return pointDepuisCorps(livraison, paysCorps);
    }

    private Mono<PointLivraison> pointDepuisCorps(PassageEnCaisseRequest livraison, String pays) {
        Double destLat = livraison.destinataireLat();
        Double destLng = livraison.destinataireLng();
        if (destLat == null || destLng == null) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Un point de livraison (position sur la carte) est obligatoire pour "
                            + "calculer la livraison"));
        }
        return Mono.just(new PointLivraison(pays, destLat, destLng));
    }

    /**
     * La livraison d'un pays a un autre : refusee aujourd'hui, anticipee dans
     * l'architecture.
     *
     * <h3>POINT D'EXTENSION de la future feature transfrontaliere</h3>
     *
     * Les frais, la logistique et les delais d'une livraison inter-pays
     * different d'une livraison domestique. Le jour ou elle ouvre, c'est ICI que
     * se branchera son bareme dedie (par couple de pays, transporteur, delai
     * annonce), au lieu du refus actuel. La detection (pays boutique != pays
     * destination) est deja faite en amont : seule la CONDUITE change.
     *
     * <p>Refuser plutot que facturer le tarif domestique est le choix honnete :
     * un tarif domestique applique a un colis international serait faux, et
     * l'acheteur paierait un montant sans rapport avec le cout reel.
     */
    private Mono<FraisEtPoint> livraisonTransfrontaliere(String paysBoutique, String paysDestination) {
        log.info("Livraison transfrontaliere refusee (feature a venir) : boutique={} "
                + "destination={}", paysBoutique, paysDestination);
        return Mono.error(RefusExplique.demandeInvalide(
                "La livraison internationale (d'un pays a un autre) n'est pas encore "
                        + "disponible. Choisissez une adresse dans le pays de la boutique."));
    }

    private Mono<Void> ecrireLesLignes(UUID commandeId,
                                       List<ClientMarketStock.LigneReservee> reservees) {
        return Flux.fromIterable(reservees)
                .concatMap(r -> {
                    CommandeLigne ligne = new CommandeLigne();
                    ligne.setCommandeId(commandeId);
                    ligne.setProduitId(r.produitId());
                    ligne.setVarianteId(r.varianteId());
                    // L'INSTANTANE. Ces valeurs ne changeront jamais, meme si
                    // la boutique renomme son article ou le supprime.
                    ligne.setNomProduit(r.nomProduit());
                    ligne.setCouleur(r.couleur());
                    ligne.setTaille(r.taille());
                    ligne.setSku(r.sku());
                    ligne.setPrixUnitaire(r.prixUnitaire());
                    ligne.setQuantite(r.quantite());
                    ligne.setMontantLigne(r.prixUnitaire() * r.quantite());
                    // Promo et canal, decides a l'achat par market-service : on les
                    // fige comme le reste de l'instantane. `depuis` retombe sur
                    // DETAIL si market (ancienne version) n'a rien transmis.
                    ligne.setSousPromotion(r.sousPromotion());
                    ligne.setPrixReference(r.prixReference());
                    ligne.setCanal(com.restart.order_service.enums.CanalVente.depuis(r.canal()));
                    ligne.preparerAvantEcriture();
                    return lignesDeCommande.save(ligne);
                })
                .then();
    }

    /**
     * Le panier passe a CONVERTI, et ses lignes sont CONSERVEES.
     *
     * <p>Les supprimer effacerait ce qui a produit les commandes. Le panier
     * converti ne genant pas — l'index unique partiel ne porte que sur
     * {@code OUVERT} — l'acheteur en obtient un neuf au prochain ajout.
     */
    private Mono<Panier> fermerLePanier(Panier panier) {
        panier.setStatut(StatutPanier.CONVERTI);
        panier.preparerAvantEcriture();
        return paniers.save(panier);
    }

    /**
     * Ramene a OUVERT un panier verrouille EN_COURS, quand le passage en caisse
     * echoue apres le verrou.
     *
     * <p>Best-effort : si la reouverture echoue — typiquement parce que
     * l'acheteur s'est deja constitue un nouveau panier OUVERT entre-temps et que
     * l'index unique partiel refuse un second OUVERT — on n'ecrase PAS l'erreur
     * d'origine. Le panier EN_COURS reste sans consequence (l'acheteur en a un
     * autre), et l'erreur reelle du passage en caisse remonte intacte.
     */
    private Mono<Void> rouvrirLePanier(Panier panier) {
        return paniers.rouvrir(panier.getId())
                .doOnNext(lignes -> {
                    if (lignes > 0) {
                        log.info("Panier {} ramene a OUVERT apres echec du passage en caisse",
                                panier.getId());
                    }
                })
                .onErrorResume(erreur -> {
                    log.warn("Panier {} NON rouvert ({})", panier.getId(),
                            erreur.getClass().getSimpleName());
                    return Mono.just(0);
                })
                .then();
    }

    /**
     * Restitue l'usage d'un code promo, best-effort.
     *
     * <p>Ne fait jamais echouer l'appelant : une annulation ou une compensation
     * ne doit pas echouer parce que le compteur d'un code n'a pas pu etre
     * decremente. L'absence de code (commande sans promo) est un non-evenement.
     */
    private Mono<Void> restituerLeCode(String code) {
        if (code == null) {
            return Mono.empty();
        }
        return promos.restituerUnUsage(code)
                .onErrorResume(erreur -> {
                    // On ne journalise PAS la valeur du code : le garde-fou
                    // AucunJustificatifDansLesJournaux refuse tout argument
                    // nomme « code », et la classe de l'erreur suffit a
                    // diagnostiquer un echec de restitution.
                    log.warn("Usage d'un code promo NON restitue ({})",
                            erreur.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /** La meme restitution, a partir du code resolu au passage en caisse. */
    private Mono<Void> restituerLeCode(PromoCode code) {
        return restituerLeCode(code == null ? null : code.getCode());
    }

    /**
     * Restitue l'usage du code promo UNIQUEMENT si la commande que l'on vient
     * d'annuler etait la DERNIERE commande remisee encore active de son passage
     * en caisse.
     *
     * <p>Un passage consomme UN usage (honorerUnUsage) mais produit une commande
     * par boutique, chacune portant le code. Rendre l'usage a chaque annulation
     * le rendrait plusieurs fois ; pire, annuler une sous-commande en gardant
     * les autres remisees libererait l'usage tout en profitant encore de la
     * remise — un contournement de plafond. On ne restitue donc qu'une fois, au
     * dernier. La commande courante est deja passee en ANNULEE en base, donc
     * exclue du comptage : un comptage a 0 signifie « c'etait la derniere ».
     *
     * <p>Rien a faire si la commande n'avait pas de code, ou pas de passage
     * (commande anterieure a la migration V6).
     */
    private Mono<Void> restituerSiDernier(Commande annulee) {
        if (annulee.getCodePromo() == null || annulee.getPassageId() == null) {
            return Mono.empty();
        }
        return commandes.compterRemiseesActivesDuPassage(annulee.getPassageId())
                .flatMap(restantes -> restantes > 0
                        ? Mono.empty()
                        : restituerLeCode(annulee.getCodePromo()));
    }

    @Override
    public Flux<CommandeResponse> mesCommandes(PorteeDeLAcheteur portee) {
        return commandes.findByAuthUserIdOrderByCreatedAtDesc(portee.authUserId())
                .concatMap(commande -> avecLignes(commande, false));
    }

    @Override
    public Mono<CommandeResponse> detail(PorteeDeLAcheteur portee, UUID commandeId) {
        return commandes.findById(commandeId)
                // L'APPARTENANCE. L'acheteur voit la sienne ; le proprietaire
                // d'une boutique voit celles de sa boutique. Tout autre cas
                // rend 404 : un 403 confirmerait que la commande existe.
                .filter(commande -> portee.authUserId().equals(commande.getAuthUserId())
                        || (portee.boutiqueId() != null
                            && portee.boutiqueId().equals(commande.getBoutiqueId())))
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> avecLignes(commande,
                        // La boutique voit la decomposition, l'acheteur non.
                        portee.boutiqueId() != null
                                && portee.boutiqueId().equals(commande.getBoutiqueId())));
    }

    @Override
    public Flux<CommandeResponse> commandesDeLaBoutique(UUID boutiqueId) {
        return commandes.findByBoutiqueIdOrderByCreatedAtDesc(boutiqueId)
                .concatMap(commande -> avecLignes(commande, true));
    }

    @Override
    public Mono<InitiationPaiementResponse> initierPaiement(PorteeDeLAcheteur portee,
                                                            UUID commandeId, String provider,
                                                            String lang) {
        return commandes.findById(commandeId)
                // L'APPARTENANCE d'abord : seul l'acheteur de la commande peut la
                // payer. Tout autre cas rend 404, comme pour le detail — un 403
                // confirmerait l'existence de la commande.
                .filter(commande -> portee.authUserId().equals(commande.getAuthUserId()))
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> {
                    // On ne paie qu'une commande encore A_PAYER. Une commande deja
                    // payee, expediee ou annulee n'a rien a encaisser : 409, l'etat
                    // s'oppose a la demande. Ce controle protege aussi contre un
                    // second paiement initie par double-clic.
                    if (commande.getStatut() != StatutCommande.A_PAYER) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Cette commande n'est pas en attente de paiement"));
                    }

                    // LE MONTANT EST CALCULE ICI, cote serveur, a partir de la
                    // commande figee : le brut des articles moins la remise deja
                    // figee. Jamais depuis le navigateur. payment-service refuse
                    // d'ailleurs par construction un montant venu du client.
                    long remise = commande.getMontantRemise() == null ? 0L
                            : commande.getMontantRemise();
                    // Le frais de livraison S'AJOUTE au net des articles : c'est
                    // ce que l'acheteur paie reellement. Fige sur la commande a
                    // la creation, jamais recalcule ni repris du client.
                    long frais = commande.getFraisLivraison() == null ? 0L
                            : commande.getFraisLivraison();
                    long aPayer = commande.getMontantArticles() - remise + frais;
                    if (aPayer <= 0) {
                        // Une commande a payer dont le net est nul ou negatif est
                        // une incoherence de donnees, pas une demande a honorer.
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Le montant a payer de cette commande est invalide"));
                    }

                    var demande = new ClientPaiement.InitierPaiement(
                            commande.getId().toString(),
                            commande.getAuthUserId(),
                            BigDecimal.valueOf(aPayer),
                            commande.getDevise(),
                            provider,
                            lang);

                    // On N'AVANCE PAS le statut : la commande reste A_PAYER. Le
                    // passage a PAYEE ne viendra que de la confirmation reelle de
                    // l'encaissement, publiee par payment-service et consommee par
                    // PaiementStatutListener. Une URL rendue ne prouve pas un
                    // paiement.
                    return paiements.initier(demande)
                            .map(initie -> new InitiationPaiementResponse(
                                    initie.paymentId(), initie.paymentUrl(), initie.statut()));
                });
    }

    @Override
    public Mono<CommandeResponse> annulerParLAcheteur(PorteeDeLAcheteur portee, UUID commandeId,
                                                      String motif) {
        return commandes.findById(commandeId)
                .filter(commande -> portee.authUserId().equals(commande.getAuthUserId()))
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> {
                    // L'acheteur n'annule que tant que rien n'est encaisse.
                    // Au-dela, c'est a Sankadi d'arbitrer : la boutique a
                    // peut-etre deja prepare le colis, et le remboursement
                    // engage de l'argent.
                    if (commande.getStatut().argentEncaisse()) {
                        return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                "Cette commande est deja payee : demander un retour "
                                        + "ou contacter le support"));
                    }
                    return annulerEtRendreLeStock(commande, portee.authUserId(),
                            RoleDeTransition.ACHETEUR, motif);
                });
    }

    /**
     * Annule et rend le stock.
     *
     * <p>Le stock est rendu APRES la transition, et non avant : si la
     * transition echoue — parce qu'un autre appel l'a devancee — le stock ne
     * doit pas avoir ete rendu pour une commande qui vit toujours.
     *
     * <p>Un echec de restitution ne fait PAS echouer l'annulation. L'acheteur a
     * droit a son annulation ; le stock non rendu est un probleme de boutique,
     * mesure et journalise, pas un motif de refuser.
     */
    Mono<CommandeResponse> annulerEtRendreLeStock(Commande commande, String parQui,
                                                  RoleDeTransition role, String motif) {
        return machine.faireAvancer(commande, StatutCommande.ANNULEE, parQui, role, motif)
                .flatMap(annulee -> inscrireLeMotif(annulee, motif))
                .flatMap(annulee -> rendreLeStockDe(annulee).thenReturn(annulee))
                // On RESTITUE l'usage du code promo, mais UNE SEULE FOIS par
                // passage en caisse : un panier donne N commandes qui partagent
                // le meme code, alors qu'un seul usage a ete consomme. Restituer
                // a chaque annulation rendrait l'usage plusieurs fois et
                // laisserait contourner le plafond du code. restituerSiDernier ne
                // rend donc l'usage qu'a l'annulation de la DERNIERE commande
                // remisee du passage. Best-effort, comme le stock : l'acheteur a
                // droit a son annulation.
                .flatMap(annulee -> restituerSiDernier(annulee).thenReturn(annulee))
                .flatMap(annulee -> avecLignes(annulee, false));
    }

    private Mono<Commande> inscrireLeMotif(Commande commande, String motif) {
        if (motif == null || motif.isBlank()) {
            return Mono.just(commande);
        }
        commande.setMotifAnnulation(motif);
        commande.preparerAvantEcriture();
        return commandes.save(commande);
    }

    /** Rend le stock des lignes d'une commande. Echoue en silence mesure. */
    Mono<Integer> rendreLeStockDe(Commande commande) {
        return lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(commande.getId())
                .collectList()
                .flatMap(lignes -> {
                    if (lignes.isEmpty()) {
                        return Mono.just(0);
                    }
                    var restitution = new ClientMarketStock.RestitutionDeStock(lignes.stream()
                            .map(l -> new ClientMarketStock.LigneARendre(
                                    l.getVarianteId(), l.getQuantite()))
                            .toList());
                    return stock.rendre(restitution)
                            .onErrorResume(erreur -> {
                                metriques.compensationEchouee();
                                log.error("Stock NON rendu pour la commande {} ({}) : "
                                                + "lignes {}", commande.getNumero(),
                                        erreur.getClass().getSimpleName(), restitution.lignes());
                                return Mono.just(0);
                            });
                });
    }

    @Override
    public Mono<CommandeResponse> fairePasserA(UUID commandeId, StatutCommande vers,
                                               String parQui, RoleDeTransition role,
                                               String motif) {
        return commandes.findById(commandeId)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> {
                    // ANNULEE passe par le chemin qui rend le stock. Sans ce
                    // detour, une annulation administrative laisserait le stock
                    // retenu — et ce serait d'autant plus invisible que
                    // l'operation aurait l'air d'avoir reussi.
                    if (vers == StatutCommande.ANNULEE) {
                        return annulerEtRendreLeStock(commande, parQui, role, motif);
                    }
                    // Les dates d'état (payée, expédiée, livrée, fenêtre de
                    // retour…) sont posées ATOMIQUEMENT par la machine, dans la
                    // même requête que le changement de statut : une contrainte
                    // exige `payee_le` dès que le statut quitte A_PAYER, et un
                    // horodatage posé après, par une seconde écriture, violait
                    // la contrainte au moment du changement de statut (500).
                    //
                    // PAYEE est le seul cas particulier : le passage ET
                    // l'écriture de l'événement `order.paid` doivent être
                    // atomiques (delivery crée la livraison sur cet événement).
                    // On délègue donc à EmetteurCommandePayee, un bean
                    // @Transactional distinct — appeler machine.faireAvancer
                    // ici n'écrirait aucune ligne d'outbox.
                    Mono<Commande> transition = (vers == StatutCommande.PAYEE)
                            ? emetteurCommandePayee.marquerPayeeEtEmettre(commande, parQui, role, motif)
                            : machine.faireAvancer(commande, vers, parQui, role, motif);
                    return transition
                            .flatMap(apres -> avecLignes(apres, role != RoleDeTransition.ACHETEUR));
                });
    }

    @Override
    public Flux<CommandeResponse> parStatut(StatutCommande statut) {
        return commandes.findAll()
                .filter(commande -> commande.getStatut() == statut)
                .concatMap(commande -> avecLignes(commande, true));
    }

    private Mono<CommandeResponse> avecLignes(Commande commande, boolean montrerLaCommission) {
        return lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(commande.getId())
                .map(l -> new LigneCommandeResponse(l.getProduitId(), l.getVarianteId(),
                        l.getNomProduit(), l.getCouleur(), l.getTaille(), l.getSku(),
                        l.getPrixUnitaire(), l.getQuantite(), l.getMontantLigne()))
                .collectList()
                .map(lignes -> rendre(commande, lignes, montrerLaCommission));
    }

    /**
     * La reponse construite depuis les lignes RESERVEES, sans relire la base.
     *
     * <p>Nom distinct de {@link #rendre} et non une surcharge : deux methodes
     * prenant {@code List<X>} et {@code List<Y>} ont la meme signature pour la
     * JVM, les parametres generiques etant effaces a la compilation.
     *
     * <p>Utilisee juste apres la creation : les lignes viennent d'etre ecrites
     * et sont deja en memoire. Les relire couterait une requete par commande
     * pour un resultat identique.
     */
    private CommandeResponse rendreDepuisLesReservees(
            Commande commande,
            List<ClientMarketStock.LigneReservee> reservees,
            boolean montrerLaCommission) {
        return rendre(commande, reservees.stream()
                .map(r -> new LigneCommandeResponse(r.produitId(), r.varianteId(),
                        r.nomProduit(), r.couleur(), r.taille(), r.sku(),
                        r.prixUnitaire(), r.quantite(), r.prixUnitaire() * r.quantite()))
                .toList(), montrerLaCommission);
    }

    /**
     * La reponse, avec ou sans la decomposition.
     *
     * <p>La commission est MASQUEE pour l'acheteur. Ce que Sankadi prend sur
     * une vente est une affaire entre Sankadi et la boutique : l'acheteur paie
     * le montant des articles et n'a pas a connaitre la repartition.
     *
     * <p>Le masquage est fait ICI, dans le service. Envoyer le champ et
     * compter sur le client pour ne pas l'afficher n'est pas une protection.
     */
    private CommandeResponse rendre(Commande commande, List<LigneCommandeResponse> lignes,
                                    boolean montrerLaCommission) {
        long remise = commande.getMontantRemise() == null ? 0L : commande.getMontantRemise();
        long frais = commande.getFraisLivraison() == null ? 0L : commande.getFraisLivraison();
        return new CommandeResponse(
                commande.getId(), commande.getNumero(), commande.getStatut(),
                commande.getBoutiqueId(), commande.getPays(),
                commande.getMontantArticles(),
                remise,
                frais,
                // Ce que l'acheteur paie : net des articles + livraison.
                commande.getMontantArticles() - remise + frais,
                commande.getCodePromo(),
                montrerLaCommission ? commande.getCommissionMontant() : null,
                montrerLaCommission ? commande.getMontantDuALaBoutique() : null,
                commande.getDevise(), commande.getAPayerJusquAu(), commande.getPayeeLe(),
                commande.getExpedieeLe(), commande.getLivreeLe(),
                commande.getRetourPossibleJusquAu(), commande.getClotureeLe(),
                commande.getMotifAnnulation(), commande.getCreatedAt(),
                commande.getLivraisonDestinataire(), commande.getLivraisonTelephone(),
                commande.getLivraisonAdresse(), commande.getLivraisonVille(),
                commande.getLivraisonCodePostal(), commande.getLivraisonPays(),
                commande.getLivraisonInstructions(),
                lignes);
    }

    /**
     * Normalise un champ optionnel : une chaine vide devient {@code null}.
     *
     * <p>Un formulaire envoie {@code ""} pour un champ non rempli, jamais
     * {@code null}. Sans cette normalisation, « pas de code postal » et
     * « code postal vide » seraient deux valeurs differentes en base, et
     * {@code codePostal != null} serait vrai sur une commande qui n'en a pas.
     */
    private static String vide(String valeur) {
        if (valeur == null) {
            return null;
        }
        String net = valeur.trim();
        return net.isEmpty() ? null : net;
    }
}
