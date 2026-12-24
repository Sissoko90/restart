package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.request.InvitationRequests.AccepterInvitation;
import com.restart.delivery_service.dto.request.InvitationRequests.ApercuDemande;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationApercu;
import com.restart.delivery_service.service.InvitationLivreurService;
import com.restart.delivery_service.util.AppelantDelivery;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Côté INVITÉ du flux d'invitation : prévisualiser une invitation, puis l'accepter.
 *
 * <h2>Le compte lié est celui de l'appelant, jamais un paramètre</h2>
 *
 * L'acceptation prend l'identité du jeton ({@link AppelantDelivery}) : c'est le
 * {@code sub} de l'invité qui devient le compte du livreur. Nul ne peut lier un
 * autre compte que le sien. Le jeton d'invitation voyage dans le CORPS (hors URL)
 * pour ne pas fuiter dans les journaux ou l'historique.
 *
 * <p>Routé par {@code gateway.produit.routes} ({@code /api/v1/deliveries} →
 * {@code /deliveries}). Le segment {@code invitations} ne recoupe aucune route de
 * {@code DeliveryController} ni du portail partenaire.
 */
@RestController
@RequestMapping("/deliveries/invitations")
public class InvitationController {

    private final InvitationLivreurService invitations;

    public InvitationController(InvitationLivreurService invitations) {
        this.invitations = invitations;
    }

    /** Je prévisualise l'invitation reçue (qui m'invite, pour quoi). 404 si invalide/échue. */
    @PostMapping("/apercu")
    public Mono<InvitationApercu> apercu(@Valid @RequestBody ApercuDemande req) {
        return invitations.apercu(req.token());
    }

    /** J'accepte : un livreur est créé pour MON compte, rattaché au partenaire. */
    @PostMapping("/accepter")
    public Mono<LivreurDetail> accepter(@Valid @RequestBody AccepterInvitation req) {
        return AppelantDelivery.identifiant().flatMap(sub -> invitations.accepter(sub, req.token()));
    }
}
