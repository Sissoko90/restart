package com.restart.order_service.erasure;

import com.restart.order_service.repository.CommandeRepository;
import com.restart.order_service.repository.PanierLigneRepository;
import com.restart.order_service.repository.PanierRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Efface les données personnelles d'un acheteur détenues par order-service.
 *
 * <h2>Les paniers partent, les commandes RESTENT</h2>
 *
 * Un panier (ouvert, abandonné ou validé) est une donnée personnelle sans
 * valeur de conservation : c'est la liste de courses d'une personne. On le
 * supprime, avec ses lignes.
 *
 * <p>Les commandes et les retours, eux, sont des <b>écritures financières</b> :
 * montant, commission, remboursement, dates. La loi impose de les conserver
 * (comptabilité, fiscalité), et ils ne portent plus rien de nominatif une fois
 * l'identité effacée dans auth-service — leur {@code auth_user_id} devient un
 * jeton opaque qui ne renvoie à personne. Les toucher ici reviendrait à détruire
 * une pièce comptable au nom du droit à l'effacement, ce que ce droit ne demande
 * pas. On ne les touche donc pas — SAUF leurs PII de LIVRAISON.
 *
 * <h2>Les PII de livraison des commandes sont anonymisées</h2>
 *
 * Conserver la commande ne veut pas dire conserver le NOM du destinataire, son
 * TÉLÉPHONE, l'ADRESSE et le point GPS : ces champs restaient nominatifs après
 * l'effacement de l'identité, contredisant la raison même du maintien (« ne
 * portent plus rien de nominatif »). On les anonymise donc sur place
 * ({@link CommandeRepository#anonymiserLivraisonPour}), en gardant les données
 * comptables intactes. Le payload PII de l'outbox {@code order.paid}, lui, est
 * vidé dès sa publication (voir {@code CommandeOutboxRepository#marquerEnvoye}) :
 * il n'existe que le temps du vol, hors de portée de cet effacement par nature.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OrderErasureService {

    private final PanierRepository panierRepository;
    private final PanierLigneRepository panierLigneRepository;
    private final CommandeRepository commandeRepository;

    /**
     * @return le nombre d'enregistrements effacés ou anonymisés (paniers
     *         supprimés + commandes anonymisées), pour le registre de preuve
     */
    public Mono<Integer> erase(String subjectId) {
        return supprimerPaniers(subjectId)
                .flatMap(paniers -> commandeRepository.anonymiserLivraisonPour(subjectId)
                        .defaultIfEmpty(0)
                        .map(commandes -> {
                            log.info("Effacement order pour {} : {} panier(s) supprimé(s), "
                                    + "{} commande(s) anonymisée(s)", subjectId, paniers, commandes);
                            return paniers + commandes;
                        }));
    }

    private Mono<Integer> supprimerPaniers(String subjectId) {
        return panierRepository.findByAuthUserId(subjectId)
                .collectList()
                .flatMap(paniers -> {
                    if (paniers.isEmpty()) {
                        return Mono.just(0);
                    }
                    return Flux.fromIterable(paniers)
                            // Les lignes D'ABORD : supprimer le panier avant ses
                            // lignes laisserait des lignes orphelines si aucune
                            // contrainte en cascade ne les emporte.
                            .flatMap(panier -> panierLigneRepository.deleteByPanierId(panier.getId())
                                    .then(panierRepository.delete(panier)))
                            .then(Mono.just(paniers.size()));
                });
    }
}
