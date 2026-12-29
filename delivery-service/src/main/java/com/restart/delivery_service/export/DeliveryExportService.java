package com.restart.delivery_service.export;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PenaliteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par delivery-service pour
 * l'export RGPD (droit d'accès, art. 15).
 *
 * <h2>Trois rôles possibles pour une même personne</h2>
 *
 * Un {@code subjectId} ({@code sub} des jetons) peut apparaître dans delivery
 * comme <b>acheteur</b> (ses missions portent destinataire, téléphone, adresse
 * fine et coordonnées), comme <b>livreur</b> (profil avec nom et contact) et
 * comme <b>partenaire</b> (adhésion avec société et coordonnées). On restitue
 * les trois.
 *
 * <h2>L'export restitue, il n'anonymise pas</h2>
 *
 * Contrairement à {@code DeliveryErasureService} — qui anonymise et conserve les
 * écritures comptables — l'export rend à la personne TOUT ce qui la concerne, en
 * clair : c'est le pendant lecture du droit d'accès. Les lignes de règlement ne
 * portent aucune donnée nominative en propre (montants + référence au livreur),
 * elles ne sont donc pas restituées ici.
 *
 * <p>Jackson 3 ({@code tools.jackson}) et non Jackson 2 : c'est l'encodeur de la
 * pile WebFlux. Un {@code JsonNode} de Jackson 2 serait silencieusement perdu à
 * la sérialisation de la réponse (corps vide, 200 trompeur).
 */
@Service
@RequiredArgsConstructor
public class DeliveryExportService {

    private final LivraisonRepository livraisons;
    private final LivreurRepository livreurs;
    private final PartenaireRepository partenaires;
    private final PenaliteRepository penalites;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String subjectId) {
        Mono<ArrayNode> missions = livraisons
                .findByAuthUserIdOrderByCreatedAtDesc(subjectId)
                .map(this::sansNew)
                .collect(mapper::createArrayNode, ArrayNode::add);

        // Profil livreur et adhésion partenaire : au plus un de chaque par
        // personne. Absent = nœud null (la personne n'a pas ce rôle), jamais une
        // erreur — l'archive dit honnêtement « rien sous ce rôle ».
        Mono<JsonNode> profilLivreur = livreurs.findByAuthUserId(subjectId)
                .map(l -> (JsonNode) sansNew(l))
                .defaultIfEmpty(mapper.nullNode());

        Mono<JsonNode> adhesionPartenaire = partenaires.findByAuthUserId(subjectId)
                .map(p -> (JsonNode) sansNew(p))
                .defaultIfEmpty(mapper.nullNode());

        // Les pénalités infligées AU partenaire le concernent (droit d'accès) : on
        // les restitue, MAIS sans l'identité de l'admin décideur/annulateur
        // (emisePar/annuleePar), qui est un tiers.
        Mono<ArrayNode> penalitesPartenaire = partenaires.findByAuthUserId(subjectId)
                .flatMapMany(p -> penalites.findByPartenaireIdOrderByCreatedAtDesc(p.getId()))
                .map(this::sansIdentiteAdmin)
                .collect(mapper::createArrayNode, ArrayNode::add);

        return Mono.zip(missions, profilLivreur, adhesionPartenaire, penalitesPartenaire).map(t -> {
            ObjectNode racine = mapper.createObjectNode();
            racine.set("livraisons", t.getT1());
            racine.set("profilLivreur", t.getT2());
            racine.set("adhesionPartenaire", t.getT3());
            racine.set("penalites", t.getT4());
            return racine;
        });
    }

    /** Pénalité pour l'export : sans l'identité de l'admin (émetteur / annulateur). */
    private ObjectNode sansIdentiteAdmin(Object penalite) {
        ObjectNode n = sansNew(penalite);
        n.remove("emisePar");
        n.remove("annuleePar");
        n.remove("annuleeLe");
        return n;
    }

    /** Sérialise l'entité, en retirant l'artefact Persistable {@code new}. */
    private ObjectNode sansNew(Object entite) {
        ObjectNode n = mapper.convertValue(entite, ObjectNode.class);
        n.remove("new");
        return n;
    }
}
