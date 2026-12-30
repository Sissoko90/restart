package com.restart.order_service.service.impl;

import com.restart.order_service.dto.request.DecisionDeRetourRequest;
import com.restart.order_service.dto.request.DemandeDeRetourRequest;
import com.restart.order_service.dto.request.ObservationVendeurRequest;
import com.restart.order_service.dto.response.RetourResponse;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.Retour;
import com.restart.order_service.enums.MotifRetour;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.enums.StatutRetour;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.exception.RefusExplique;
import com.restart.order_service.metrics.OrderMetrics;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.RetourRepository;
import com.restart.order_service.security.PorteeDeLAcheteur;
import com.restart.order_service.service.IRetourService;
import com.restart.order_service.service.MachineDeCommande;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Les retours, arbitres par Sankadi.
 *
 * <h2>Pourquoi la commande change d'etat en meme temps que le retour</h2>
 *
 * Un retour ouvert fait passer la commande en {@code RETOUR_EN_COURS}, ce qui
 * l'empeche d'etre cloturee par le balayeur — donc empeche la boutique d'etre
 * payee pendant l'arbitrage. Sans ce couplage, un retour serait accepte sur une
 * commande deja soldee, et Sankadi devrait reprendre l'argent a la boutique.
 *
 * <p>Un refus la renvoie a {@code LIVREE}, et sa fenetre de retour COURT
 * TOUJOURS : un acheteur dont le motif etait mal choisi peut redemander. C'est
 * voulu, et c'est pourquoi l'index unique ne bloque que les retours ouverts.
 *
 * <h2>JAMAIS_RECU est le seul motif acceptable avant la livraison</h2>
 *
 * Les autres supposent qu'on a vu l'article. Un colis qui n'arrive pas se
 * signale depuis {@code EXPEDIEE}, et sans fenetre : il n'y a pas de date de
 * livraison pour la faire courir, et exiger une livraison avant de signaler une
 * non-livraison serait absurde.
 */
@Service
public class RetourServiceImpl implements IRetourService {

    private static final Logger log = LoggerFactory.getLogger(RetourServiceImpl.class);

    private final RetourRepository retours;
    private final CommandeRepository commandes;
    private final MachineDeCommande machine;
    private final CommandeServiceImpl commandeService;
    private final OrderMetrics metriques;

    public RetourServiceImpl(RetourRepository retours, CommandeRepository commandes,
                             MachineDeCommande machine, CommandeServiceImpl commandeService,
                             OrderMetrics metriques) {
        this.retours = retours;
        this.commandes = commandes;
        this.machine = machine;
        this.commandeService = commandeService;
        this.metriques = metriques;
    }

    @Override
    public Mono<RetourResponse> demander(PorteeDeLAcheteur portee, UUID commandeId,
                                         DemandeDeRetourRequest demande) {
        return commandes.findById(commandeId)
                // L'APPARTENANCE, et 404 en cas de refus : un 403 confirmerait
                // que la commande existe.
                .filter(commande -> portee.authUserId().equals(commande.getAuthUserId()))
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> verifierQuOnPeutDemander(commande, demande.motif())
                        // Mono.defer et non then(retours.ouvertDe(...)) : un
                        // argument de then est evalue a l'ASSEMBLAGE de la
                        // chaine, donc la base serait interrogee meme quand la
                        // verification ci-dessus echoue. Le resultat serait
                        // jete, mais la requete aurait eu lieu.
                        //
                        // Trouve par RetourServiceImplTest, dont le mock non
                        // stubbe rendait null : la preuve que l'appel partait
                        // avant que l'erreur ne remonte.
                        .then(Mono.defer(() -> retours.ouvertDe(commandeId)
                                // Un retour deja ouvert : 409 et non un second
                                // dossier. L'index unique partiel le refuserait
                                // de toute facon, mais une erreur de contrainte
                                // ne dit rien a l'acheteur.
                                .flatMap(deja -> Mono.<Retour>error(new RefusExplique(
                                        HttpStatus.CONFLICT,
                                        "Une demande de retour est deja en cours sur "
                                                + "cette commande")))
                                .switchIfEmpty(Mono.defer(() -> ecrire(commande, portee, demande)))))
                        .flatMap(retour -> machine.faireAvancer(commande,
                                        StatutCommande.RETOUR_EN_COURS, portee.authUserId(),
                                        RoleDeTransition.ACHETEUR, demande.motif().name())
                                .thenReturn(retour))
                        .map(retour -> rendre(retour, commande.getNumero())));
    }

    /**
     * Les trois conditions d'une demande recevable.
     *
     * <p>Rend un {@code Mono} vide quand tout va bien, et une erreur sinon. Un
     * booleen aurait oblige l'appelant a choisir le message, donc a le
     * dupliquer sur chaque chemin.
     */
    private Mono<Void> verifierQuOnPeutDemander(Commande commande, MotifRetour motif) {
        StatutCommande statut = commande.getStatut();

        if (motif == MotifRetour.JAMAIS_RECU) {
            // Un colis qui n'arrive pas se signale des l'expedition, et sans
            // fenetre : il n'y a pas de date de livraison pour la faire courir.
            if (statut != StatutCommande.EXPEDIEE && statut != StatutCommande.LIVREE) {
                return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                        "Un colis non recu ne peut etre signale qu'apres son expedition"));
            }
            return Mono.empty();
        }

        if (statut != StatutCommande.LIVREE) {
            return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                    "Un retour ne peut etre demande qu'apres la livraison"));
        }

        LocalDateTime echeance = commande.getRetourPossibleJusquAu();
        if (echeance == null || echeance.isBefore(LocalDateTime.now())) {
            // L'echeance est celle STOCKEE sur la commande, pas un recalcul
            // depuis le delai configure : l'acheteur a droit a la fenetre qu'on
            // lui a annoncee, meme si le reglage a change depuis.
            return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                    "La periode de retour est passee"));
        }
        return Mono.empty();
    }

    private Mono<Retour> ecrire(Commande commande, PorteeDeLAcheteur portee,
                                DemandeDeRetourRequest demande) {
        Retour retour = new Retour();
        retour.setCommandeId(commande.getId());
        retour.setDemandePar(portee.authUserId());
        retour.setMotif(demande.motif());
        retour.setCommentaire(demande.commentaire());
        retour.setStatut(StatutRetour.DEMANDE);
        retour.preparerAvantEcriture();
        return retours.save(retour)
                .doOnNext(ecrit -> {
                    metriques.retour("demande");
                    log.info("Retour demande sur la commande {} : motif {}",
                            commande.getNumero(), demande.motif());
                });
    }

    @Override
    public Flux<RetourResponse> mesRetours(PorteeDeLAcheteur portee, UUID commandeId) {
        return commandes.findById(commandeId)
                .filter(commande -> portee.authUserId().equals(commande.getAuthUserId()))
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMapMany(commande -> retours.findByCommandeIdOrderByCreatedAtDesc(commandeId)
                        // L'acheteur ne voit pas QUI chez Sankadi a tranche :
                        // nommer l'agent l'expose a la pression d'un vendeur.
                        .map(retour -> rendreSansLAgent(retour, commande.getNumero())));
    }

    @Override
    public Mono<RetourResponse> arbitrer(UUID retourId, DecisionDeRetourRequest decision,
                                         String decidePar) {
        if (!decision.accepte()
                && (decision.motifDecision() == null || decision.motifDecision().isBlank())) {
            // La contrainte `retour_refus_motive` le refuserait aussi, mais une
            // erreur de contrainte ne dit rien a l'agent qui remplit le
            // formulaire.
            return Mono.error(new RefusExplique(HttpStatus.BAD_REQUEST,
                    "Un refus doit porter un motif"));
        }

        StatutRetour vers = decision.accepte() ? StatutRetour.ACCEPTE : StatutRetour.REFUSE;

        return transiter(retourId, StatutRetour.DEMANDE, vers, retour -> {
            retour.setDecidePar(decidePar);
            retour.setDecideLe(LocalDateTime.now());
            retour.setMotifDecision(decision.motifDecision());
        }).flatMap(retour -> suiteDeLArbitrage(retour, decision.accepte(), decidePar));
    }

    /**
     * Ce que l'arbitrage entraine sur la COMMANDE.
     *
     * <p>Un refus la renvoie a {@code LIVREE} : elle reprend son cours, le
     * balayeur pourra la cloturer, et la boutique sera payee. Une acceptation la
     * laisse en {@code RETOUR_EN_COURS} — donc non cloturable, donc la boutique
     * n'est pas payee tant que l'article n'est pas revenu.
     */
    private Mono<RetourResponse> suiteDeLArbitrage(Retour retour, boolean accepte,
                                                   String decidePar) {
        metriques.retour(accepte ? "accepte" : "refuse");

        return commandes.findById(retour.getCommandeId())
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(commande -> {
                    if (accepte) {
                        return Mono.just(rendre(retour, commande.getNumero()));
                    }
                    return machine.faireAvancer(commande, StatutCommande.LIVREE, decidePar,
                                    RoleDeTransition.ADMIN, "Retour refuse")
                            .thenReturn(rendre(retour, commande.getNumero()));
                });
    }

    @Override
    public Mono<RetourResponse> marquerRecu(UUID retourId, String parQui) {
        return transiter(retourId, StatutRetour.ACCEPTE, StatutRetour.RECU,
                retour -> retour.setRecuLe(LocalDateTime.now()))
                .flatMap(retour -> commandes.findById(retour.getCommandeId())
                        .switchIfEmpty(Mono.error(OrderException::introuvable))
                        // LE STOCK EST RENDU ICI, et pas a l'acceptation : a
                        // l'acceptation, l'article n'etait pas encore reparti,
                        // et recrediter la boutique l'aurait fait vendre deux
                        // fois le meme exemplaire.
                        .flatMap(commande -> commandeService.rendreLeStockDe(commande)
                                .doOnNext(rendues -> log.info(
                                        "Retour recu sur la commande {} : {} ligne(s) "
                                                + "rendues au stock",
                                        commande.getNumero(), rendues))
                                .thenReturn(rendre(retour, commande.getNumero()))));
    }

    @Override
    public Mono<RetourResponse> rembourser(UUID retourId, String parQui) {
        return retours.findById(retourId)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(retour -> commandes.findById(retour.getCommandeId())
                        .switchIfEmpty(Mono.error(OrderException::introuvable))
                        .flatMap(commande -> transiter(retourId, StatutRetour.RECU,
                                StatutRetour.REMBOURSE, aEcrire -> {
                                    // Le montant est celui de la COMMANDE, et
                                    // non une valeur fournie par l'agent : un
                                    // montant saisi a la main est un montant
                                    // qui finit par differer de ce qui a ete
                                    // encaisse.
                                    //
                                    // ON REMBOURSE CE QUI A ETE PAYE, PAS LE
                                    // BRUT. L'acheteur a paye montant_articles
                                    // MOINS la remise du code promo (voir
                                    // CommandeServiceImpl.rendre). Rembourser
                                    // montant_articles tout court rendrait a
                                    // l'acheteur plus que ce qu'il a verse des
                                    // qu'un code s'est applique — Sankadi
                                    // financerait la difference. On borne a
                                    // zero : la contrainte commande_remise_bornee
                                    // garantit deja remise <= articles, mais un
                                    // garde-fou explicite coute moins cher qu'un
                                    // remboursement negatif.
                                    long articles = commande.getMontantArticles() == null
                                            ? 0L : commande.getMontantArticles();
                                    long remise = commande.getMontantRemise() == null
                                            ? 0L : commande.getMontantRemise();
                                    aEcrire.setMontantRembourse(Math.max(0L, articles - remise));
                                    aEcrire.setRembourseLe(LocalDateTime.now());
                                })
                                .flatMap(rembourse -> machine.faireAvancer(commande,
                                                StatutCommande.REMBOURSEE, parQui,
                                                RoleDeTransition.ADMIN, "Retour rembourse")
                                        .doOnNext(apres -> metriques.retour("rembourse"))
                                        .thenReturn(rendre(rembourse, commande.getNumero())))));
    }

    /**
     * La file de travail : TOUS les dossiers ouverts, et non les seuls non
     * tranches.
     *
     * <h3>Ce que cette methode rendait, et ce que cela coutait</h3>
     *
     * Elle filtrait sur {@code DEMANDE} seul. Or c'est la seule lecture de
     * retours qu'un administrateur puisse appeler — {@code mesRetours} filtre
     * sur l'acheteur, et l'inventaire des routes de ce service n'en montre
     * aucune autre. Un retour accepte disparaissait donc de la console, et
     * avec lui le seul moyen d'atteindre {@code marquerRecu} et
     * {@code rembourser}, qui demandent son identifiant.
     *
     * <p>Autrement dit : <b>le stock d'un retour accepte n'etait jamais rendu
     * a la boutique, et l'acheteur n'etait jamais rembourse</b>. Les deux
     * endpoints existaient, repondaient, et n'avaient aucun appelant possible.
     *
     * <p>C'est le motif deja rencontre une vingtaine de fois dans ce depot :
     * du travail qui existe, se voit, et ne fait rien. Il n'a pas ete mesure
     * sur le service en marche — obtenir un jeton d'administrateur demande le
     * second facteur de la personne — mais releve en listant les routes de
     * lecture du service, ce qui suffit a etablir une absence.
     *
     * <h3>Le nom n'est plus « en attente d'arbitrage »</h3>
     *
     * Il decrivait le filtre, qui etait le defaut. Deux des trois etats rendus
     * sont deja arbitres : ils attendent une reception, puis un remboursement.
     * {@code FileDArbitrageFigee} continue de surveiller l'age des seuls
     * {@code DEMANDE}, par {@code compterEnAttenteDArbitrage} — une file dont
     * la tete ne bouge plus est bien le signal voulu, et melanger les etats
     * l'aurait dilue.
     */
    @Override
    public Flux<RetourResponse> dossiersOuverts() {
        return retours.dossiersOuverts()
                .concatMap(retour -> commandes.findById(retour.getCommandeId())
                        .map(commande -> rendre(retour, commande.getNumero()))
                        // Une commande introuvable pour un retour existant ne
                        // doit pas faire disparaitre le retour de la file :
                        // c'est precisement le dossier qu'il faut regarder.
                        .defaultIfEmpty(rendre(retour, null)));
    }

    @Override
    public Flux<RetourResponse> retoursDeLaBoutique(UUID boutiqueId) {
        return retours.retoursDeLaBoutique(boutiqueId)
                .concatMap(retour -> commandes.findById(retour.getCommandeId())
                        .map(commande -> rendrePourBoutique(retour, commande.getNumero()))
                        // Une commande introuvable ne doit pas faire disparaitre
                        // le retour : la boutique a le droit de le voir quand meme.
                        .defaultIfEmpty(rendrePourBoutique(retour, null)));
    }

    @Override
    public Mono<RetourResponse> deposerObservationVendeur(UUID boutiqueId, UUID retourId,
                                                          ObservationVendeurRequest observation) {
        boolean texteVide = observation.observation() == null || observation.observation().isBlank();
        boolean preuvesVides = observation.preuves() == null || observation.preuves().isEmpty();
        if (texteVide && preuvesVides) {
            // Une version sans texte ni preuve n'apporte rien a l'arbitrage.
            return Mono.error(new RefusExplique(HttpStatus.BAD_REQUEST,
                    "Votre version doit porter un texte ou au moins une preuve"));
        }

        return retours.findById(retourId)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(retour -> commandes.findById(retour.getCommandeId())
                        .switchIfEmpty(Mono.error(OrderException::introuvable))
                        // L'APPARTENANCE, et 404 en cas de refus : une boutique
                        // tierce ne doit pas meme apprendre que ce dossier existe.
                        .filter(commande -> boutiqueId.equals(commande.getBoutiqueId()))
                        .switchIfEmpty(Mono.error(OrderException::introuvable))
                        .flatMap(commande -> {
                            // La boutique donne sa version AVANT l'arbitrage : une
                            // fois Sankadi a tranche, elle serait sans objet. Et
                            // elle ne touche JAMAIS le statut.
                            if (retour.getStatut() != StatutRetour.DEMANDE) {
                                return Mono.error(new RefusExplique(HttpStatus.CONFLICT,
                                        "Votre version ne peut etre ajoutee que tant que "
                                                + "Sankadi n'a pas tranche"));
                            }
                            retour.setObservationVendeur(
                                    texteVide ? null : observation.observation());
                            retour.setObservationVendeurPreuves(
                                    joindrePreuves(observation.preuves()));
                            retour.setObservationVendeurLe(LocalDateTime.now());
                            retour.preparerAvantEcriture();
                            return retours.save(retour)
                                    .doOnNext(ecrit -> {
                                        metriques.retour("observation");
                                        log.info("Observation vendeur deposee sur le retour {} "
                                                + "(commande {})", retourId, commande.getNumero());
                                    })
                                    .map(ecrit -> rendrePourBoutique(ecrit, commande.getNumero()));
                        }));
    }

    /**
     * La transition d'un retour, sous verrou optimiste.
     *
     * <p>Meme principe que pour la commande : le {@code WHERE statut = attendu}
     * est dans l'instruction. Deux agents qui arbitrent le meme dossier en meme
     * temps ne peuvent pas le trancher deux fois.
     */
    private Mono<Retour> transiter(UUID retourId, StatutRetour attendu, StatutRetour vers,
                                   java.util.function.Consumer<Retour> aPoser) {
        return retours.findById(retourId)
                .switchIfEmpty(Mono.error(OrderException::introuvable))
                .flatMap(retour -> {
                    if (!retour.getStatut().peutAllerVers(vers)) {
                        return Mono.error(OrderException.transitionRefusee(
                                retour.getStatut().name(), vers.name()));
                    }
                    return retours.changerStatut(retourId, attendu, vers)
                            .flatMap(lignes -> {
                                if (lignes == 0) {
                                    return Mono.error(OrderException.transitionRefusee(
                                            retour.getStatut().name(), vers.name()));
                                }
                                // Les champs de la decision sont ecrits APRES
                                // la transition : si la transition est perdue
                                // au profit d'un autre agent, rien n'a ete
                                // ecrit sur le dossier.
                                return retours.findById(retourId)
                                        .flatMap(frais -> {
                                            aPoser.accept(frais);
                                            frais.preparerAvantEcriture();
                                            return retours.save(frais);
                                        });
                            });
                });
    }

    /** Le rendu COMPLET : administration (agent nomme + version de la boutique). */
    private RetourResponse rendre(Retour retour, String numeroDeCommande) {
        return construire(retour, numeroDeCommande, true, true);
    }

    /**
     * Le rendu de l'ACHETEUR : sans l'identite de l'agent qui a tranche, et sans
     * la version de la boutique. Nommer l'agent l'expose a la pression d'un
     * vendeur ; la version de la boutique est une piece d'arbitrage versee a
     * Sankadi, pas un debat direct acheteur-vendeur.
     */
    private RetourResponse rendreSansLAgent(Retour retour, String numeroDeCommande) {
        return construire(retour, numeroDeCommande, false, false);
    }

    /**
     * Le rendu de la BOUTIQUE : sans l'agent Sankadi, mais AVEC sa propre
     * version (c'est elle qui l'a deposee).
     */
    private RetourResponse rendrePourBoutique(Retour retour, String numeroDeCommande) {
        return construire(retour, numeroDeCommande, false, true);
    }

    /**
     * Le constructeur commun des trois rendus. {@code avecAgent} decide si
     * {@code decidePar} est rendu ; {@code avecObservation} si la version de la
     * boutique l'est — car ces deux champs sont les seuls qui changent d'un
     * destinataire a l'autre.
     */
    private RetourResponse construire(Retour retour, String numeroDeCommande,
                                      boolean avecAgent, boolean avecObservation) {
        return new RetourResponse(retour.getId(), retour.getCommandeId(), numeroDeCommande,
                retour.getMotif(), retour.getCommentaire(), retour.getStatut(),
                avecAgent ? retour.getDecidePar() : null,
                retour.getDecideLe(), retour.getMotifDecision(),
                retour.getRecuLe(), retour.getMontantRembourse(), retour.getRembourseLe(),
                retour.getCreatedAt(),
                avecObservation ? retour.getObservationVendeur() : null,
                avecObservation ? retour.getObservationVendeurLe() : null,
                avecObservation ? decouperPreuves(retour.getObservationVendeurPreuves()) : List.of());
    }

    /** Les preuves sont stockees une par ligne ; on en rend une liste propre. */
    private static List<String> decouperPreuves(String brut) {
        if (brut == null || brut.isBlank()) {
            return List.of();
        }
        return Arrays.stream(brut.split("\n"))
                .map(String::trim)
                .filter(ligne -> !ligne.isEmpty())
                .toList();
    }

    /**
     * L'inverse : une liste de references bornee, recollee ligne par ligne.
     *
     * <p>Le plafond de huit porte sur le STOCKAGE, pas sur la liste recue : une
     * seule reference truffee de sauts de ligne recollerait huit lignes et plus,
     * et {@code decouperPreuves} les relirait comme autant de preuves. On eclate
     * donc chaque reference sur ses sauts de ligne AVANT de plafonner — le
     * separateur ne peut pas etre injecte pour contourner la borne.
     */
    private static String joindrePreuves(List<String> references) {
        if (references == null || references.isEmpty()) {
            return null;
        }
        String joint = references.stream()
                .filter(ref -> ref != null && !ref.isBlank())
                .flatMap(ref -> Arrays.stream(ref.split("[\\r\\n]+")))
                .map(String::trim)
                .filter(ligne -> !ligne.isEmpty())
                .limit(8)
                .collect(Collectors.joining("\n"));
        return joint.isEmpty() ? null : joint;
    }
}
