package com.restart.delivery_service.service;

import com.restart.commons.livraison.CommandePayeeEvent;
import com.restart.delivery_service.client.ClientGeo;
import com.restart.delivery_service.client.ClientMarket;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.repository.LivraisonRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Optional;
import java.util.UUID;

/**
 * Crée une livraison à partir d'une commande payée ({@code order.paid}).
 *
 * <h2>La commande est déjà payée : on ne perd pas la mission</h2>
 *
 * Les dépendances externes (coordonnées de collecte chez market, distance chez
 * geo) sont best-effort et résolues HORS transaction : si elles sont en panne, la
 * mission est créée quand même (coordonnées nulles, distance nulle), et le
 * dispatch les complétera. Seule l'écriture base est transactionnelle et
 * idempotente ({@link EnregistrementLivraison}).
 *
 * <h2>Le flux d'ouverture</h2>
 *
 * {@code CREEE} (save + registre) → {@code DEVIS} (tarif client repris de
 * l'événement, rémunération versionnée) → {@code CONFIRMEE} (la commande étant
 * payée, aucune confirmation manuelle n'est requise). La boutique déclarera
 * ensuite {@code PRETE_RETRAIT}.
 */
@Service
public class CreationLivraisonService {

    private static final Logger log = LoggerFactory.getLogger(CreationLivraisonService.class);
    private static final String DEVISE_DEFAUT = "XOF";

    private final LivraisonRepository livraisons;
    private final EnregistrementLivraison enregistrement;
    private final MachineDeLivraison machine;
    private final DevisService devis;
    private final ClientMarket clientMarket;
    private final ClientGeo clientGeo;

    public CreationLivraisonService(LivraisonRepository livraisons,
                                    EnregistrementLivraison enregistrement,
                                    MachineDeLivraison machine,
                                    DevisService devis,
                                    ClientMarket clientMarket,
                                    ClientGeo clientGeo) {
        this.livraisons = livraisons;
        this.enregistrement = enregistrement;
        this.machine = machine;
        this.devis = devis;
        this.clientMarket = clientMarket;
        this.clientGeo = clientGeo;
    }

    /**
     * Traite un événement {@code order.paid}. Issues définitives (créée, doublon,
     * référence illisible) terminent par un {@link Mono#empty()} : l'appelant
     * acquitte. Seule une panne base remonte, pour un nouveau traitement.
     */
    public Mono<Void> creerDepuisPaiement(CommandePayeeEvent event) {
        UUID commandeId;
        try {
            commandeId = UUID.fromString(event.commandeId());
        } catch (IllegalArgumentException | NullPointerException e) {
            log.warn("order.paid ignoré : identifiant de commande illisible « {} »",
                    event.commandeId());
            return Mono.empty();
        }
        UUID boutiqueId = parseUuid(event.boutiqueId());

        return livraisons.findByCommandeId(commandeId)
                .flatMap(existante -> {
                    log.info("Livraison déjà créée pour la commande {} : événement absorbé",
                            commandeId);
                    return Mono.<Void>empty();
                })
                .switchIfEmpty(Mono.defer(() -> creer(event, commandeId, boutiqueId)));
    }

    private Mono<Void> creer(CommandePayeeEvent event, UUID commandeId, UUID boutiqueId) {
        return clientMarket.pickup(boutiqueId).map(Optional::of).defaultIfEmpty(Optional.empty())
                .flatMap(pickupOpt -> {
                    Double origLat = pickupOpt.map(ClientMarket.BoutiquePickup::latitude).orElse(null);
                    Double origLng = pickupOpt.map(ClientMarket.BoutiquePickup::longitude).orElse(null);
                    return clientGeo.distanceMetres(event.pays(), event.latitude(), event.longitude(),
                                    origLat, origLng)
                            .map(Optional::of).defaultIfEmpty(Optional.empty())
                            .flatMap(distanceOpt ->
                                    persister(event, commandeId, boutiqueId, pickupOpt, distanceOpt));
                });
    }

    private Mono<Void> persister(CommandePayeeEvent event, UUID commandeId, UUID boutiqueId,
                                 Optional<ClientMarket.BoutiquePickup> pickup,
                                 Optional<Long> distance) {
        Livraison livraison = construire(event, commandeId, boutiqueId, pickup);

        return enregistrement.creerSiNouvelle(livraison, commandeId)
                .flatMap(saved -> appliquerDevis(saved, event, distance.orElse(null)))
                .doOnSuccess(v -> log.info("Livraison ouverte pour la commande {}", commandeId))
                .then();
    }

    private Mono<Void> appliquerDevis(Livraison saved, CommandePayeeEvent event, Long distanceM) {
        long tarifClient = event.fraisLivraison() == null ? 0L : event.fraisLivraison();
        String devise = event.devise() == null || event.devise().isBlank()
                ? DEVISE_DEFAUT : event.devise();
        DevisService.Devis d = devis.calculer(tarifClient);

        return livraisons.enregistrerDevis(saved.getId(), tarifClient, d.remuneration(),
                        d.version(), devise, null, distanceM, null)
                .then(machine.faireAvancer(saved, StatutLivraison.DEVIS,
                        "order-service", RoleDeTransition.SYSTEME, null))
                .flatMap(apresDevis -> machine.faireAvancer(apresDevis, StatutLivraison.CONFIRMEE,
                        "order-service", RoleDeTransition.SYSTEME, null))
                .then();
    }

    private Livraison construire(CommandePayeeEvent event, UUID commandeId, UUID boutiqueId,
                                 Optional<ClientMarket.BoutiquePickup> pickup) {
        Livraison l = new Livraison();
        l.setReferenceUnique(ReferenceLivraison.nouvelle());
        l.setCommandeId(commandeId);
        l.setBoutiqueId(boutiqueId);
        l.setAuthUserId(event.acheteurAuthUserId());

        pickup.ifPresent(p -> {
            l.setCollectePays(p.pays());
            l.setCollecteVille(p.ville());
            l.setCollecteAdresse(p.adresse());
            l.setCollecteLatitude(p.latitude());
            l.setCollecteLongitude(p.longitude());
        });

        l.setDestDestinataire(event.destinataire());
        l.setDestTelephone(event.telephone());
        l.setDestPays(event.pays());
        l.setDestVille(event.ville());
        l.setDestAdresse(event.adresse());
        l.setDestCommune(event.commune());
        l.setDestQuartier(event.quartier());
        l.setDestRepere(event.repere());
        l.setDestLatitude(event.latitude());
        l.setDestLongitude(event.longitude());
        // tarif / devise posés à l'étape DEVIS.
        return l;
    }

    private static UUID parseUuid(String valeur) {
        if (valeur == null || valeur.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(valeur);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
