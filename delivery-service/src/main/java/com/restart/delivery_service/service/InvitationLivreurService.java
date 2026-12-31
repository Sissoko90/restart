package com.restart.delivery_service.service;

import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.delivery_service.client.ClientNotification;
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
import java.util.Map;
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

    private static final String MODELE_INVITATION = "delivery.invitation-livreur";
    private static final String EMETTEUR = "delivery-service";

    private final PartenaireRepository partenaires;
    private final InvitationLivreurRepository invitations;
    private final VehiculeRepository vehicules;
    private final FleetService flotte;
    private final ClientNotification notifications;
    private final com.restart.delivery_service.client.ClientMedia media;
    private final SecureRandom aleatoire = new SecureRandom();
    private final long ttlJours;

    public InvitationLivreurService(PartenaireRepository partenaires,
                                    InvitationLivreurRepository invitations,
                                    VehiculeRepository vehicules,
                                    FleetService flotte,
                                    ClientNotification notifications,
                                    com.restart.delivery_service.client.ClientMedia media,
                                    @Value("${delivery.invitation.ttl-jours:7}") long ttlJours) {
        this.partenaires = partenaires;
        this.invitations = invitations;
        this.vehicules = vehicules;
        this.flotte = flotte;
        this.notifications = notifications;
        this.media = media;
        this.ttlJours = ttlJours;
    }

    /** Les types média attendus pour les pièces d'un livreur invité. */
    private static final String TYPE_PIECE_LIVREUR = "PIECE_LIVREUR";
    private static final String TYPE_PERMIS_LIVREUR = "PERMIS_LIVREUR";
    private static final String TYPE_PHOTO_LIVREUR = "PHOTO_LIVREUR";

    /**
     * La carte {@code documentId → type attendu} des pièces jointes à vérifier.
     * On n'y met que les références renseignées (une entrée nulle ferait échouer
     * {@code Map.of}) ; {@code exigerProprietaire} sait sauter une carte vide.
     */
    private static Map<String, String> piecesLivreur(InviterLivreur req) {
        java.util.Map<String, String> pieces = new java.util.LinkedHashMap<>();
        ajouterSiPresent(pieces, req.pieceIdentiteRef(), TYPE_PIECE_LIVREUR);
        ajouterSiPresent(pieces, req.permisRef(), TYPE_PERMIS_LIVREUR);
        ajouterSiPresent(pieces, req.photoProfilRef(), TYPE_PHOTO_LIVREUR);
        return pieces;
    }

    private static void ajouterSiPresent(Map<String, String> cible, String ref, String type) {
        if (ref != null && !ref.isBlank()) {
            // Clé = documentId : réutiliser le MÊME document pour deux pièces de types
            // différents écraserait silencieusement le type attendu (collision de clé),
            // et la pièce non retenue ne serait jamais vérifiée. On refuse (400).
            String precedent = cible.putIfAbsent(ref, type);
            if (precedent != null && !precedent.equals(type)) {
                throw com.restart.delivery_service.exception.RefusExplique.demandeInvalide(
                        "Un même document ne peut pas servir pour deux pièces différentes");
            }
        }
    }

    // ------------------------------------------------------------------
    // Côté partenaire émetteur
    // ------------------------------------------------------------------

    /** J'émets une invitation. Le jeton en clair n'est rendu qu'ici, une seule fois. */
    public Mono<InvitationCreee> inviter(String sub, InviterLivreur req) {
        return resoudre(sub).flatMap(partenaire ->
                verifierVehicule(req.vehiculeId(), partenaire.getId())
                        // Les pièces jointes doivent appartenir au partenaire émetteur
                        // (c'est lui qui les a téléversées) et porter le bon type.
                        // Fail-closed : media indisponible → 503, pièce d'autrui ou
                        // type faux → 400 (voir ClientMedia.exigerProprietaire). Les
                        // références absentes sont écartées (champ non renseigné).
                        .then(media.exigerProprietaire(sub, piecesLivreur(req)))
                        .then(Mono.defer(() -> {
                    String jeton = nouveauJeton();
                    InvitationLivreur inv = new InvitationLivreur();
                    inv.setPartenaireId(partenaire.getId());
                    inv.setNom(req.nom());
                    inv.setTelephone(req.telephone());
                    inv.setEmail(req.email());
                    inv.setZoneBaseId(req.zoneBaseId());
                    inv.setCapaciteMax(req.capaciteMax());
                    inv.setVehiculeId(req.vehiculeId());
                    // Pièces téléversées par le partenaire, portées au livreur à
                    // l'acceptation (validées ensuite par l'admin).
                    inv.setPieceIdentiteRef(req.pieceIdentiteRef());
                    inv.setPermisRef(req.permisRef());
                    inv.setPhotoProfilRef(req.photoProfilRef());
                    inv.setTokenHash(empreinte(jeton));
                    inv.setStatut(StatutInvitation.EN_ATTENTE);
                    inv.setExpireLe(LocalDateTime.now().plusDays(ttlJours));
                    inv.preparerAvantEcriture();
                    return invitations.save(inv)
                            .flatMap(e -> notifierInvite(req, jeton, partenaire.getNom())
                                    .thenReturn(new InvitationCreee(versDetail(e), jeton)));
                })));
    }

    /**
     * Fait porter le code à l'invité par courriel — best-effort, jamais bloquant
     * pour la création.
     *
     * <h3>Courriel seulement, et pas de SMS automatique</h3>
     *
     * L'invité n'a pas (encore) de compte : la notification part vers une
     * COORDONNÉE directe (cf {@link DemandeDeNotification#versCoordonnee}), pas vers
     * un {@code destinataireId}. On n'envoie QUE par courriel : le SMS est une
     * dépense et une surface d'abus (cf la discipline de notification-service), et
     * un partenaire pourrait saisir n'importe quel numéro. Le partenaire garde de
     * toute façon le code affiché une fois, à transmettre comme il veut.
     *
     * <h3>Le code voyage en VARIABLE, jamais en lien</h3>
     *
     * Le gabarit {@code delivery.invitation-livreur} compose un courriel avec
     * {@code code} + {@code partenaire} ; il n'y a PAS de {@code lien} (le jeton ne
     * doit pas finir dans une URL, cf la règle « jetons hors de l'URL »). Une
     * publication ratée est avalée par {@link ClientNotification} : l'invitation
     * existe, le partenaire peut toujours transmettre le code lui-même.
     */
    private Mono<Void> notifierInvite(InviterLivreur req, String jeton, String partenaireNom) {
        if (req.email() == null || req.email().isBlank()) {
            return Mono.empty();
        }
        return notifications.publier(DemandeDeNotification.versCoordonnee(
                null, req.email(), CanalDeNotification.COURRIEL, MODELE_INVITATION,
                Map.of("code", jeton, "partenaire", partenaireNom == null ? "" : partenaireNom),
                EMETTEUR));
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
                                        sub, inv.getNom(), null, inv.getTelephone(),
                                        null, null, inv.getPhotoProfilRef(), null,
                                        TypePrestation.PARTNER_MANAGED, inv.getPartenaireId(),
                                        inv.getZoneBaseId(), null, inv.getCapaciteMax(), inv.getVehiculeId(),
                                        inv.getPieceIdentiteRef(), inv.getPermisRef()),
                                        com.restart.delivery_service.enums.StatutValidation.EN_ATTENTE)
                                : Mono.error(DeliveryException.conflit(
                                        "Invitation déjà utilisée ou expirée"))));
    }

    // ------------------------------------------------------------------
    // Périmètre & utilitaires
    // ------------------------------------------------------------------

    /** Le partenaire APPROUVÉ, ACTIF et non anonymisé derrière ce compte ; 404 sinon. */
    private Mono<Partenaire> resoudre(String sub) {
        return partenaires.findByAuthUserId(sub)
                .filter(this::partenaireRecevable)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    /** Son seul identifiant, même règle que {@link #resoudre}. */
    private Mono<UUID> resoudreId(String sub) {
        return resoudre(sub).map(Partenaire::getId);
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
