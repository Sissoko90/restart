package com.restart.delivery_service.erasure;

import com.restart.delivery_service.repository.EvaluationLivreurRepository;
import com.restart.delivery_service.repository.InvitationLivreurRepository;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.PartenaireWebhookRepository;
import com.restart.delivery_service.repository.PenaliteRepository;
import com.restart.delivery_service.repository.TraceLivraisonRepository;
import com.restart.delivery_service.repository.WebhookEnvoiRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Efface les données personnelles d'une personne détenues par delivery-service.
 *
 * <h2>Deux rôles possibles pour une même personne</h2>
 *
 * Un {@code subjectId} ({@code sub} des jetons) peut être, dans delivery :
 * <ul>
 *   <li><b>un acheteur</b> — ses missions portent le nom du destinataire, un
 *       téléphone, une adresse fine et des coordonnées exactes. On les
 *       <b>anonymise</b> (voir {@link LivraisonRepository#anonymiserDestinationPour}).</li>
 *   <li><b>un livreur</b> — son profil porte nom et téléphone. On les
 *       <b>anonymise</b> et on le désactive (voir
 *       {@link LivreurRepository#anonymiserPour}).</li>
 *   <li><b>un partenaire</b> — son adhésion porte un nom de société et des
 *       coordonnées de contact. On les <b>anonymise</b> et on le désactive
 *       (voir {@link PartenaireRepository#anonymiserPour}).</li>
 *   <li><b>un invité / un partenaire émetteur</b> — les invitations de livreur
 *       portent un nom et un contact (celui de l'invité, et des tiers saisis par
 *       le partenaire). On les <b>anonymise</b> (voir
 *       {@link InvitationLivreurRepository#anonymiserPour}).</li>
 *   <li><b>un acheteur qui a NOTÉ un livreur</b> — son évaluation porte un
 *       commentaire libre (PII rédigée par lui). On l'<b>anonymise</b> (commentaire
 *       effacé, notes chiffrées conservées — voir
 *       {@link EvaluationLivreurRepository#anonymiserCommentairesPour}).</li>
 *   <li><b>une piste de livraison</b> — le trajet durable révèle où va le livreur
 *       et où habite l'acheteur. On la <b>supprime</b> (elle ne porte que des
 *       coordonnées, aucune valeur comptable à garder — voir
 *       {@link TraceLivraisonRepository#supprimerPour}).</li>
 * </ul>
 *
 * <h2>Les lignes RESTENT (effacer n'est pas supprimer)</h2>
 *
 * Missions et lignes de règlement sont des écritures : une livraison est liée à
 * une commande (facturation), une ligne de règlement est la rémunération due au
 * prestataire. La loi impose de les conserver ; les supprimer au nom de
 * l'effacement casserait des références comptables sans rien protéger de plus.
 * On écrase donc les champs identifiants et on garde {@code auth_user_id}, qui
 * devient un jeton opaque une fois l'identité effacée dans auth-service.
 *
 * <p>La ligne de règlement n'est pas touchée ici : elle ne porte aucune donnée
 * nominative en propre (montants + référence au livreur, lui-même anonymisé).
 *
 * <p>Pas de transaction englobante (comme market-service) : les anonymisations
 * sont indépendantes et idempotentes ; un échec partiel laisse l'événement non
 * acquitté, donc rejoué — ré-écrire des valeurs déjà posées est sans effet.
 *
 * <p><b>{@code zipDelayError} et non {@code zip}</b> : si une anonymisation
 * échoue, les autres doivent tout de même s'exécuter (ne pas laisser PLUS de PII
 * que nécessaire), tout en faisant échouer l'ensemble pour que l'événement soit
 * rejoué jusqu'à succès complet. Un {@code zip} simple annulerait les frères dès
 * la première erreur.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DeliveryErasureService {

    private final LivraisonRepository livraisons;
    private final LivreurRepository livreurs;
    private final PartenaireRepository partenaires;
    private final InvitationLivreurRepository invitations;
    private final EvaluationLivreurRepository evaluations;
    private final TraceLivraisonRepository traces;
    private final PartenaireWebhookRepository webhooks;
    private final WebhookEnvoiRepository webhookEnvois;
    private final PenaliteRepository penalites;

    /**
     * @return le nombre d'enregistrements traités (missions + profil livreur +
     *         adhésion partenaire + invitations anonymisés, points de piste
     *         supprimés), pour le registre de preuve RGPD.
     */
    public Mono<Integer> erase(String subjectId) {
        return Mono.zipDelayError(
                        livraisons.anonymiserDestinationPour(subjectId),
                        livreurs.anonymiserPour(subjectId),
                        partenaires.anonymiserPour(subjectId),
                        invitations.anonymiserPour(subjectId),
                        // MARQUER d'abord, SUPPRIMER ensuite : le marqueur empêche
                        // qu'un relevé en vol recrée un point entre la suppression et
                        // la fin de la course. L'inverse laisserait une fenêtre où un
                        // point effacé pourrait réapparaître.
                        traces.marquerEffaceePour(subjectId)
                                .then(traces.supprimerPour(subjectId)),
                        // Un partenaire effacé ne doit plus être notifié : on coupe sa
                        // config de rappel et on annule ses envois encore en attente.
                        // (Le relais refuserait déjà d'envoyer — partenaire non recevable —
                        // mais on évite ainsi des tentatives inutiles et une config vivante
                        // sur un compte disparu.)
                        webhooks.desactiverPourSujet(subjectId),
                        webhookEnvois.annulerEnAttentePourSujet(subjectId),
                        // Le COMMENTAIRE libre d'une évaluation rédigée par l'acheteur
                        // est de la PII. Les notes chiffrées restent (anonymes), le
                        // commentaire est effacé. Sans cela, un avis nominatif
                        // survivait à l'effacement de son auteur.
                        // Textes libres de PII à anonymiser, regroupés en UNE source
                        // (zipDelayError plafonne à 8 sources typées) : le commentaire
                        // d'évaluation rédigé par l'acheteur, ET la note d'une pénalité
                        // rédigée par l'admin au sujet du partenaire. Dans les deux cas
                        // le texte est vidé, les données chiffrées/comptables restent.
                        Mono.zipDelayError(
                                evaluations.anonymiserCommentairesPour(subjectId),
                                penalites.anonymiserNotesPour(subjectId))
                                .map(x -> x.getT1() + x.getT2()))
                .map(t -> t.getT1() + t.getT2() + t.getT3() + t.getT4() + t.getT5()
                        + t.getT6() + t.getT7() + t.getT8())
                .doOnSuccess(n -> log.info("{} enregistrement(s) traité(s) pour {}", n, subjectId));
    }
}
