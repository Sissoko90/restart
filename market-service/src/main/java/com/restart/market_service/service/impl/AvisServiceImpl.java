package com.restart.market_service.service.impl;

import com.restart.market_service.dto.request.AvisRequest;
import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.entities.Avis;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.mapper.MarketMapper;
import com.restart.market_service.metrics.MarketMetrics;
import com.restart.market_service.repository.AvisRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.security.PorteeDuCatalogue;
import com.restart.market_service.service.IAvisService;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les avis clients.
 *
 * <h2>On ne note que ce qu'on a le droit de VOIR</h2>
 *
 * Chaque operation passe par la portee du catalogue. Sans cela, un particulier
 * pourrait noter un article reserve aux professionnels, ou d'un autre pays —
 * et surtout APPRENDRE qu'il existe, puisque la reponse differerait selon que
 * l'identifiant est connu ou non.
 *
 * <h2>Un vendeur ne note pas sa propre boutique</h2>
 *
 * Le controle est explicite, et le refus est explique : c'est une regle
 * comprehensible, pas une suspicion.
 */
@Service
public class AvisServiceImpl implements IAvisService {

    private final AvisRepository avis;
    private final ProduitRepository produits;
    private final MarketMetrics metriques;

    public AvisServiceImpl(AvisRepository avis, ProduitRepository produits,
                           MarketMetrics metriques) {
        this.avis = avis;
        this.produits = produits;
        this.metriques = metriques;
    }

    @Override
    public Mono<AvisResponse> deposer(PorteeDuCatalogue portee, UUID produitId,
                                      AvisRequest demande) {
        return visible(portee, produitId)
                .flatMap(produit -> {
                    if (portee.boutiqueId() != null
                            && portee.boutiqueId().equals(produit.getBoutiqueId())) {
                        return Mono.<Avis>error(RefusExplique.etatIncompatible(
                                "Vous ne pouvez pas noter un article de votre propre "
                                        + "boutique."));
                    }
                    return avis.findByProduitIdAndAuthUserId(produitId, portee.authUserId())
                            .defaultIfEmpty(nouveau(produitId, portee.authUserId()));
                })
                .flatMap(existant -> {
                    existant.setNote(demande.note());
                    existant.setCommentaire(demande.commentaire());
                    // Toute ecriture repart EN_ATTENTE : un commentaire
                    // approuve puis remplace par un autre texte contournerait
                    // la moderation.
                    existant.setStatutModeration(StatutModeration.EN_ATTENTE);
                    existant.setMotifDecision(null);
                    existant.setDecidePar(null);
                    existant.setDecideLe(null);
                    return avis.save(existant);
                })
                // Les agregats sont recalcules : si l'avis etait APPROUVE et
                // repasse EN_ATTENTE, il ne doit plus compter dans la moyenne.
                .flatMap(sauve -> produits.reconcilierLesAgregats(produitId)
                        .thenReturn(sauve))
                .map(MarketMapper::versReponse);
    }

    @Override
    public Flux<AvisResponse> publies(PorteeDuCatalogue portee, UUID produitId,
                                      int page, int taille) {
        return visible(portee, produitId)
                .flatMapMany(produit -> avis.publiesPourProduit(produitId, taille, page * taille))
                .map(MarketMapper::versReponse);
    }

    @Override
    public Mono<AvisResponse> mien(String authUserId, UUID produitId) {
        // Pas d'avis encore : on rend un Mono VIDE (→ 204 par le controleur), pas
        // un 404. « Je n'ai pas encore note » est l'etat NORMAL d'un premier
        // affichage de fiche, pas une ressource introuvable : un 404 y polluait
        // la console du navigateur a chaque produit non encore note.
        return avis.findByProduitIdAndAuthUserId(produitId, authUserId)
                .map(MarketMapper::versReponse);
    }

    private Mono<com.restart.market_service.entities.Produit> visible(
            PorteeDuCatalogue portee, UUID produitId) {
        return produits.parIdentifiantVisible(produitId, portee.administrateur(),
                        portee.boutiqueId(), portee.professionnel(), portee.pays())
                // Noter un article qu'on n'a pas le droit de voir est un refus
                // de PORTEE, au meme titre qu'ouvrir sa fiche. Le compter ici
                // aussi : sinon la metrique ne verrait qu'une moitie du trafic
                // refuse, et une campagne de sondage par les avis passerait
                // inapercue.
                .switchIfEmpty(Mono.defer(() -> {
                    metriques.horsPortee();
                    return Mono.error(MarketException.introuvable());
                }));
    }

    private Avis nouveau(UUID produitId, String authUserId) {
        Avis neuf = new Avis();
        neuf.setProduitId(produitId);
        neuf.setAuthUserId(authUserId);
        return neuf;
    }
}
