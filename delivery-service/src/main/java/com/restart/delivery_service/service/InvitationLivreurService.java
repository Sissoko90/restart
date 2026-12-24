package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.request.FleetRequests.LivreurCreate;
import com.restart.delivery_service.dto.request.InvitationRequests.InviterLivreur;
import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationApercu;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationCreee;
import com.restart.delivery_service.dto.response.InvitationResponses.InvitationDetail;
import com.restart.delivery_service.entities.InvitationLivreur;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutInvitation;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.enums.TypePrestation;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.InvitationLivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.VehiculeRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Le flux d'INVITATION de livreur : un partenaire convie quelqu'un à devenir SON
 * livreur ; le {@code livreur} n'existe qu'à l'ACCEPTATION, par l'invité
 * lui-même.
 *
 * <h2>Pourquoi ce détour plutôt qu'une liaison directe</h2>
 *
 * Un {@code livreur} EST un compte auth ({@code auth_user_id} unique). Lier un
 * {@code authUserId} arbitraire fourni par le partenaire associerait — ou
 * squatterait — le compte d'un tiers sans consentement. Ici, le partenaire ne
 * fournit JAMAIS d'{@code authUserId} : il invite un contact et le compte
 * rattaché est celui de l'invité qui accepte, pris de SON jeton ({@code sub}).
 *
 * <h2>Le jeton et l'usage unique</h2>
 *
 * On tire un jeton CSPRNG, on n'en stocke que l'empreinte SHA-256, et on le rend
 * une seule fois au partenaire (à charge pour lui de le transmettre). L'aperçu et
 * l'acceptation reprennent ce jeton dans le CORPS (hors URL). L'acceptation est à
 * usage unique : {@link InvitationLivreurRepository#reclamer} tranche en base
 * ({@code WHERE statut = 'EN_ATTENTE' AND expire_le >} maintenant), sans fenêtre.
 */
@Service
public class InvitationLivreurService {

    private final PartenaireRepository partenaires;
    private final InvitationLivreurRepository invitations;
    private final VehiculeRepository vehicules;
    private final FleetService flotte;
    private final SecureRandom aleatoire = new SecureRandom();
    private final long ttlJours;

    public InvitationLivreurService(PartenaireRepository partenaires,
                                    InvitationLivreurRepository invitations,
                                    VehiculeRepository vehicules,
                                    FleetService flotte,
                                    @Value("${delivery.invitation.ttl-jours:7}") long ttlJours) {
        this.partenaires = partenaires;
        this.invitations = invitations;
        this.vehicules = vehicules;
        this.flotte = flotte;
        this.ttlJours = ttlJours;
    }

    // ------------------------------------------------------------------
    // Côté partenaire émetteur
    // ------------------------------------------------------------------

    /** J'émets une invitation. Le jeton en clair n'est rendu qu'ici, une seule fois. */
    public Mono<InvitationCreee> inviter(String sub, InviterLivreur req) {
        return resoudreId(sub).flatMap(partId ->
                verifierVehicule(req.vehiculeId(), partId).then(Mono.defer(() -> {
                    String jeton = nouveauJeton();
                    InvitationLivreur inv = new InvitationLivreur();
                    inv.setPartenaireId(partId);
                    inv.setNom(req.nom());
                    inv.setTelephone(req.telephone());
                    inv.setEmail(req.email());
                    inv.setZoneBaseId(req.zoneBaseId());
                    inv.setCapaciteMax(req.capaciteMax());
                    inv.setVehiculeId(req.vehiculeId());
                    inv.setTokenHash(empreinte(jeton));
                    inv.setStatut(StatutInvitation.EN_ATTENTE);
                    inv.setExpireLe(LocalDateTime.now().plusDays(ttlJours));
                    inv.preparerAvantEcriture();
                    return invitations.save(inv)
                            .map(e -> new InvitationCreee(versDetail(e), jeton));
                })));
    }

    /** Mes invitations (jamais le jeton ni son empreinte). */
    public Flux<InvitationDetail> mesInvitations(String sub) {
        return resoudreId(sub).flatMapMany(partId ->
                invitations.findByPartenaireIdOrderByCreatedAtDesc(partId)
                        .map(InvitationLivreurService::versDetail));
    }

    /** Je révoque une de MES invitations encore ouvertes (404 sinon). */
    public Mono<Void> revoquer(String sub, UUID id) {
        return resoudreId(sub).flatMap(partId ->
                invitations.revoquerDuPartenaire(id, partId)
                        .flatMap(lignes -> lignes > 0
                                ? Mono.empty()
                                : Mono.error(DeliveryException.introuvable())));
    }

    // ------------------------------------------------------------------
    // Côté invité
    // ------------------------------------------------------------------

    /**
     * Aperçu avant acceptation : juste de quoi décider. 404 si invalide/échue/close,
     * OU si le partenaire émetteur n'est plus APPROUVÉ, actif et non anonymisé —
     * même garde opaque que {@link InvitationLivreurRepository#reclamer}, pour ne
     * pas laisser prévisualiser une invitation qui ne pourrait de toute façon plus
     * être acceptée.
     */
    public Mono<InvitationApercu> apercu(String token) {
        return invitations.findByTokenHash(empreinte(token))
                .filter(this::ouverte)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(inv -> partenaires.findById(inv.getPartenaireId())
                        .filter(this::partenaireRecevable)
                        .map(p -> new InvitationApercu(
                                p.getNom() == null ? "" : p.getNom(),
                                inv.getNom(), inv.getStatut().name(), inv.getExpireLe()))
                        .switchIfEmpty(Mono.error(DeliveryException.introuvable())));
    }

    /**
     * J'accepte l'invitation : un livreur est créé pour MON compte ({@code sub}),
     * rattaché au partenaire émetteur, en {@code PARTNER_MANAGED}.
     *
     * <h3>Transactionnel : la réclamation et la création vont ensemble</h3>
     *
     * On réclame l'invitation (usage unique, atomique) PUIS on crée le livreur. Si
     * la création échoue — par exemple le compte est déjà un livreur (409 de
     * {@link FleetService#creerLivreur}) — la transaction annule la réclamation :
     * l'invitation reste utilisable. Zéro ligne réclamée = déjà prise, révoquée ou
     * échue → conflit.
     */
    @Transactional
    public Mono<LivreurDetail> accepter(String sub, String token) {
        return invitations.findByTokenHash(empreinte(token))
                .filter(this::ouverte)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .flatMap(inv -> invitations.reclamer(inv.getId(), sub)
                        .flatMap(lignes -> lignes > 0
                                ? flotte.creerLivreur(new LivreurCreate(
                                        sub, inv.getNom(), inv.getTelephone(),
                                        TypePrestation.PARTNER_MANAGED, inv.getPartenaireId(),
                                        inv.getZoneBaseId(), inv.getCapaciteMax(), inv.getVehiculeId()))
                                : Mono.error(DeliveryException.conflit(
                                        "Invitation déjà utilisée ou expirée"))));
    }

    // ------------------------------------------------------------------
    // Périmètre & utilitaires
    // ------------------------------------------------------------------

    /** APPROUVÉ, ACTIF et non anonymisé ; 404 sinon. Même règle que le reste du portail. */
    private Mono<UUID> resoudreId(String sub) {
        return partenaires.findByAuthUserId(sub)
                .filter(this::partenaireRecevable)
                .map(Partenaire::getId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    /** Un partenaire recevable : approuvé, opérationnel et non effacé. */
    private boolean partenaireRecevable(Partenaire p) {
        return p.getStatut() == StatutPartenaire.APPROUVE
                && Boolean.TRUE.equals(p.getActif())
                && p.getAnonymiseLe() == null;
    }

    /** Un véhicule pré-rattaché doit appartenir au partenaire (404 sinon). */
    private Mono<Void> verifierVehicule(UUID vehiculeId, UUID partId) {
        if (vehiculeId == null) {
            return Mono.empty();
        }
        return vehicules.findById(vehiculeId)
                .filter(v -> partId.equals(v.getPartenaireId()))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                .then();
    }

    /** Ouverte = en attente ET non échue. La garde SQL de {@code reclamer} fait foi. */
    private boolean ouverte(InvitationLivreur inv) {
        return inv.getStatut() == StatutInvitation.EN_ATTENTE
                && inv.getExpireLe() != null
                && inv.getExpireLe().isAfter(LocalDateTime.now());
    }

    private String nouveauJeton() {
        byte[] buf = new byte[32];
        aleatoire.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /** Empreinte SHA-256 hexadécimale. Opération CPU, non bloquante. */
    private String empreinte(String valeur) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(valeur.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    private static InvitationDetail versDetail(InvitationLivreur inv) {
        return new InvitationDetail(
                inv.getId(), inv.getNom(), inv.getTelephone(), inv.getEmail(),
                inv.getStatut() == null ? null : inv.getStatut().name(),
                inv.getExpireLe(), inv.getAccepteLe(), inv.getCreatedAt());
    }
}
