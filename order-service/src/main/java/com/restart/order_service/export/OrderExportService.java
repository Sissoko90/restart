package com.restart.order_service.export;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.restart.order_service.entities.Commande;
import com.restart.order_service.entities.Panier;
import com.restart.order_service.repository.CommandeLigneRepository;
import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.PanierLigneRepository;
import com.restart.order_service.repository.PanierRepository;
import com.restart.order_service.repository.RetourRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par order-service pour l'export.
 *
 * <h2>L'export va PLUS LARGE que l'effacement</h2>
 *
 * L'effacement ne touche que les paniers (les commandes sont des écritures
 * financières, conservées). L'export, lui, doit RESTITUER tout ce qui concerne
 * la personne : commandes (avec leurs lignes et leurs retours) ET paniers (avec
 * leurs lignes). Les retours se lisent par commande — il n'existe pas de finder
 * par demandeur.
 */
@Service
@RequiredArgsConstructor
public class OrderExportService {

    private final CommandeRepository commandes;
    private final CommandeLigneRepository lignesDeCommande;
    private final RetourRepository retours;
    private final PanierRepository paniers;
    private final PanierLigneRepository lignesDePanier;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String authUserId) {
        Mono<ArrayNode> cmds = commandes.findByAuthUserIdOrderByCreatedAtDesc(authUserId)
                .flatMap(this::composerCommande)
                .collect(mapper::createArrayNode, ArrayNode::add);

        Mono<ArrayNode> pns = paniers.findByAuthUserId(authUserId)
                .flatMap(this::composerPanier)
                .collect(mapper::createArrayNode, ArrayNode::add);

        return Mono.zip(cmds, pns).map(t -> {
            ObjectNode racine = mapper.createObjectNode();
            racine.set("commandes", t.getT1());
            racine.set("paniers", t.getT2());
            return racine;
        });
    }

    private Mono<ObjectNode> composerCommande(Commande commande) {
        ObjectNode n = sansNew(commande);
        Mono<ArrayNode> lignes = lignesDeCommande.findByCommandeIdOrderByCreatedAtAsc(commande.getId())
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add);
        Mono<ArrayNode> rets = retours.findByCommandeIdOrderByCreatedAtDesc(commande.getId())
                .map(this::retourPourLAcheteur)
                .collect(mapper::createArrayNode, ArrayNode::add);
        return Mono.zip(lignes, rets).map(t -> {
            n.set("lignes", t.getT1());
            n.set("retours", t.getT2());
            return n;
        });
    }

    private Mono<ObjectNode> composerPanier(Panier panier) {
        ObjectNode n = sansNew(panier);
        return lignesDePanier.findByPanierIdOrderByCreatedAtAsc(panier.getId())
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add)
                .map(lignes -> {
                    n.set("lignes", lignes);
                    return n;
                });
    }

    /** Sérialise l'entité, en retirant l'artefact Persistable {@code new}. */
    private ObjectNode sansNew(Object entite) {
        ObjectNode n = mapper.convertValue(entite, ObjectNode.class);
        n.remove("new");
        return n;
    }

    /**
     * Un retour pour l'export de l'ACHETEUR.
     *
     * <p>L'export part sous le compte de l'acheteur : il ne doit pas être une
     * porte dérobée sur ce que l'API lui masque déjà. On retire donc les mêmes
     * champs que {@code RetourServiceImpl.construire} cache à l'acheteur —
     * l'identité de l'agent qui a tranché ({@code decidePar}) et la version de
     * la boutique ({@code observationVendeur*}), pièce d'arbitrage interne. Le
     * reste (motif, commentaire, états, dates, montant, motif de décision) est
     * bien SA donnée, et reste exporté. Cette liste doit suivre {@code construire}.
     */
    private ObjectNode retourPourLAcheteur(Object retour) {
        ObjectNode n = sansNew(retour);
        n.remove("decidePar");
        n.remove("observationVendeur");
        n.remove("observationVendeurLe");
        n.remove("observationVendeurPreuves");
        return n;
    }
}
