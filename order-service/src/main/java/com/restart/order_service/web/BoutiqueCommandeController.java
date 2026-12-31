package com.restart.order_service.web;

import com.restart.order_service.constants.CheminsDesCommandes;
import com.restart.order_service.dto.response.CommandeResponse;
import com.restart.order_service.dto.response.StatistiquesDeVente;
import com.restart.order_service.enums.RoleDeTransition;
import com.restart.order_service.enums.StatutCommande;
import com.restart.order_service.exception.OrderException;
import com.restart.order_service.security.ResolveurDePortee;
import com.restart.order_service.service.ICommandeService;
import com.restart.order_service.service.StatistiquesDeVenteService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les commandes recues par la boutique de l'utilisateur courant.
 *
 * <h2>La boutique n'a QU'UNE transition : « c'est pret »</h2>
 *
 * Elle declare le colis prepare. Elle ne constate ni l'encaissement — c'est
 * Sankadi qui encaisse — ni la livraison, ni l'expedition : c'est la logistique
 * qui remet le colis, et demain logistics-service qui le constatera.
 *
 * <p>Et elle ne DECIDE pas des retours. C'est tout l'interet de
 * l'intermediaire : un retour accepte par Sankadi ne se refuse pas. La boutique
 * en est informee ET consultee — elle VOIT ses retours et depose sa version via
 * {@link BoutiqueRetourController} —, mais c'est Sankadi qui tranche.
 *
 * <h2>La boutique de l'appelant n'est jamais dans le chemin</h2>
 *
 * Elle est resolue depuis le jeton, via market-service. Un
 * {@code /boutique/{boutiqueId}/commandes} laisserait un vendeur lire les
 * commandes d'un concurrent — ses prix, ses volumes, ses clients.
 */
@RestController
@RequestMapping(CheminsDesCommandes.BOUTIQUE)
public class BoutiqueCommandeController {

    private final ICommandeService commandes;
    private final ResolveurDePortee portees;
    private final StatistiquesDeVenteService statistiques;

    public BoutiqueCommandeController(ICommandeService commandes, ResolveurDePortee portees,
                                      StatistiquesDeVenteService statistiques) {
        this.commandes = commandes;
        this.portees = portees;
        this.statistiques = statistiques;
    }

    /**
     * Les commandes de MA boutique.
     *
     * <p>Rend 404 pour un compte sans boutique, et non une liste vide : une
     * liste vide laisserait croire qu'on a une boutique sans commandes, alors
     * qu'on n'a pas de boutique.
     */
    @GetMapping("/commandes")
    public Flux<CommandeResponse> mesCommandesRecues() {
        return portees.courante()
                .flatMapMany(portee -> portee.boutiqueId() == null
                        ? Flux.error(OrderException.introuvable())
                        : commandes.commandesDeLaBoutique(portee.boutiqueId()));
    }

    /**
     * Les STATISTIQUES DE VENTE de MA boutique sur une fenetre de jours.
     *
     * <p>Meme regle que les commandes recues : la boutique vient du jeton, et un
     * compte sans boutique recoit 404 (pas une synthese a zero, qui laisserait
     * croire a une boutique sans ventes). La fenetre est bornee : une valeur
     * absurde ne doit pas lancer un balayage integral de la table.
     */
    @GetMapping("/stats")
    public Mono<StatistiquesDeVente> mesStatistiquesDeVente(
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(365, jours));
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : statistiques.pourLaBoutique(portee.boutiqueId(), fenetre));
    }

    /**
     * Je declare le colis pret.
     *
     * <p>L'appartenance est verifiee : seule la boutique concernee peut
     * declarer. Sans ce controle, un vendeur ferait avancer la commande d'un
     * autre — et donc son encaissement.
     */
    @PostMapping("/commandes/{commandeId}/preparee")
    public Mono<CommandeResponse> declarerPreparee(@PathVariable UUID commandeId) {
        return portees.courante()
                .flatMap(portee -> portee.boutiqueId() == null
                        ? Mono.error(OrderException.introuvable())
                        : commandes.detail(portee, commandeId)
                                .filter(commande -> portee.boutiqueId()
                                        .equals(commande.boutiqueId()))
                                .switchIfEmpty(Mono.error(OrderException::introuvable))
                                .flatMap(commande -> commandes.fairePasserA(commandeId,
                                        StatutCommande.PREPAREE, portee.authUserId(),
                                        RoleDeTransition.BOUTIQUE, null)));
    }
}
