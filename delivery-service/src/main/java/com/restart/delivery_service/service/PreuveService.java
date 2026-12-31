package com.restart.delivery_service.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.restart.commons.livraison.LivraisonStatutEvent;
import com.restart.commons.livraison.LivraisonTopics;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.delivery_service.client.ClientNotification;
import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.OutboxMessage;
import com.restart.delivery_service.entities.Preuve;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.TypePreuve;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.OutboxRepository;
import com.restart.delivery_service.repository.PreuveRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * La preuve de remise par code à usage unique (OTP).
 *
 * <h2>Le code n'existe en clair qu'en transit</h2>
 *
 * À l'entrée en livraison, on tire un code, on en stocke SEULEMENT l'empreinte
 * SHA-256 dans {@code preuve}, et on envoie le code en clair à l'acheteur via
 * notification-service. À la remise, le livreur saisit le code dicté par
 * l'acheteur : on compare les empreintes. delivery ne conserve jamais le code.
 *
 * <h2>Le GPS n'est pas une preuve</h2>
 *
 * Une position se falsifie et n'atteste pas la remise au bon destinataire. La
 * seule preuve qui fait passer {@code LIVREE} est l'OTP vérifié (la photo est un
 * complément, jamais suffisante seule).
 *
 * <h2>Le forçage est plafonné</h2>
 *
 * Chaque saisie erronée incrémente un compteur ; au-delà du plafond, la preuve
 * se verrouille et il faut un nouveau code. Le code a aussi une échéance : un
 * code intercepté ne vaut pas indéfiniment.
 */
@Service
public class PreuveService {

    private static final Logger log = LoggerFactory.getLogger(PreuveService.class);
    private static final String MODELE_OTP = "livraison.otp";
    private static final String EMETTEUR = "delivery-service";

    private final LivraisonRepository livraisons;
    private final PreuveRepository preuves;
    private final LivreurRepository livreurs;
    private final MachineDeLivraison machine;
    private final ClientNotification notifications;
    private final OutboxRepository outbox;
    private final ObjectMapper objectMapper;
    private final TransactionalOperator remiseTx;
    private final SecureRandom aleatoire = new SecureRandom();

    private final int longueur;
    private final long ttlMinutes;
    private final int tentativesMax;

    public PreuveService(LivraisonRepository livraisons, PreuveRepository preuves,
                         LivreurRepository livreurs, MachineDeLivraison machine,
                         ClientNotification notifications,
                         OutboxRepository outbox, ObjectMapper objectMapper,
                         ReactiveTransactionManager txManager,
                         @Value("${delivery.otp.longueur:6}") int longueur,
                         @Value("${delivery.otp.ttl-minutes:120}") long ttlMinutes,
                         @Value("${delivery.otp.tentatives-max:5}") int tentativesMax) {
        this.livraisons = livraisons;
        this.preuves = preuves;
        this.livreurs = livreurs;
        this.machine = machine;
        this.notifications = notifications;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
        // Transaction CIBLÉE pour le seul chemin de succès de la remise (voir
        // verifier) : reserverTentative reste HORS transaction, pour que la
        // tentative consommée survive à un code faux.
        this.remiseTx = TransactionalOperator.create(txManager);
        this.longueur = longueur;
        this.ttlMinutes = ttlMinutes;
        this.tentativesMax = tentativesMax;
    }

    /**
     * Le livreur part en livraison : la mission passe {@code EN_LIVRAISON}, la
     * COMMANDE est prévenue (outbox → {@code EXPEDIEE}) et un OTP est émis vers
     * l'acheteur, en UNE transaction. L'écriture outbox s'engage avec le
     * changement d'état (fiable) ; la publication de la notification OTP reste
     * best-effort (elle ne fait pas échouer la transition).
     */
    @Transactional
    public Mono<Livraison> demarrerLivraison(UUID deliveryId, String parQui, RoleDeTransition role) {
        return chargerEnPortee(deliveryId, parQui, role)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.EN_LIVRAISON,
                        parQui, role, "Départ en livraison"))
                .flatMap(mission -> publierStatutCommande(mission, LivraisonStatutEvent.EN_LIVRAISON)
                        .thenReturn(mission))
                .flatMap(this::emettreEtEnvoyer);
    }

    /**
     * Renvoie un nouveau code (l'ancien devient caduc). La mission doit être
     * {@code EN_LIVRAISON} : on ne renvoie pas un code pour une remise déjà faite
     * ou pas encore commencée.
     */
    @Transactional
    public Mono<Livraison> renvoyerCode(UUID deliveryId, String parQui, RoleDeTransition role) {
        return chargerEnPortee(deliveryId, parQui, role)
                .flatMap(mission -> mission.getStatut() == StatutLivraison.EN_LIVRAISON
                        ? emettreEtEnvoyer(mission)
                        : Mono.error(DeliveryException.conflit(
                                "Renvoi impossible : la mission n'est pas en livraison")));
    }

    /**
     * Le livreur saisit le code dicté par l'acheteur. S'il correspond, la mission
     * passe {@code LIVREE}. Sinon, la tentative est consommée (plafonnée).
     *
     * <h3>Volontairement NON {@code @Transactional}</h3>
     *
     * La réservation d'une tentative DOIT s'engager même quand la vérification
     * échoue ensuite. Une méthode transactionnelle qui lève une erreur sur un
     * code faux annulerait cet incrément (rollback) — le plafond ne compterait
     * jamais, et le forçage deviendrait illimité. On ne met donc pas de
     * transaction englobante sur toute la méthode : la réservation
     * ({@code reserverTentative}) et le refus restent indépendants.
     *
     * <p>En revanche le seul chemin de SUCCÈS (avancer {@code LIVREE}, écrire
     * l'événement dans l'outbox, marquer la preuve) est enveloppé dans une
     * transaction CIBLÉE ({@code remiseTx}), pour que ces trois écritures soient
     * atomiques : on ne veut pas d'une mission {@code LIVREE} dont la commande
     * n'apprendrait jamais la livraison (événement d'outbox perdu). La réservation
     * de tentative reste hors de cette transaction. Un rejeu demeure idempotent.
     */
    public Mono<Livraison> verifierEtRemettre(UUID deliveryId, String codeSaisi,
                                              String parQui, RoleDeTransition role) {
        return chargerEnPortee(deliveryId, parQui, role).flatMap(mission -> {
            // Idempotence : une remise déjà constatée (double clic, rejeu) rend la
            // mission telle quelle plutôt qu'un conflit.
            if (mission.getStatut() == StatutLivraison.LIVREE) {
                return Mono.just(mission);
            }
            if (mission.getStatut() != StatutLivraison.EN_LIVRAISON) {
                return Mono.error(DeliveryException.conflit(
                        "Remise impossible : statut " + mission.getStatut()));
            }
            return preuves.findByDeliveryIdAndType(deliveryId, TypePreuve.OTP)
                    .switchIfEmpty(Mono.error(DeliveryException.conflit("Aucun code de remise émis")))
                    .flatMap(preuve -> verifier(mission, preuve, codeSaisi, parQui, role));
        });
    }

    private Mono<Livraison> verifier(Livraison mission, Preuve preuve, String codeSaisi,
                                     String parQui, RoleDeTransition role) {
        if (Boolean.TRUE.equals(preuve.getValidee())) {
            return Mono.just(mission); // déjà validée : idempotent
        }
        if (preuve.getExpireLe() != null && preuve.getExpireLe().isBefore(LocalDateTime.now())) {
            return Mono.error(DeliveryException.conflit("Code expiré : en demander un nouveau"));
        }
        // Réserve la tentative AVANT de comparer : l'écriture s'engage d'elle-même
        // (pas de transaction englobante), donc un code faux laisse bien la
        // tentative consommée. 0 ligne = plafond atteint (ou déjà validée) : verrou.
        return preuves.reserverTentative(preuve.getId(), tentativesMax).flatMap(reserve -> {
            if (reserve == 0) {
                return Mono.error(DeliveryException.conflit(
                        "Trop de tentatives : code verrouillé, en demander un nouveau"));
            }
            if (codeSaisi == null || !empreinte(codeSaisi).equals(preuve.getCodeHash())) {
                return Mono.error(DeliveryException.codeInvalide());
            }
            // Succès : trois écritures qui doivent être ATOMIQUES — avancer la
            // mission (LIVREE), écrire dans l'outbox l'événement qui fera passer la
            // COMMANDE à LIVREE (il ouvre la fenêtre de retour), et marquer la
            // preuve validée. On les engage dans UNE transaction CIBLÉE : si l'une
            // échoue, tout est annulé — on évite le cas où la mission serait LIVREE
            // sans que la commande l'apprenne jamais (événement perdu). La
            // réservation de tentative, elle, reste HORS de cette transaction (déjà
            // engagée plus haut). Un rejeu demeure idempotent (verrou optimiste côté
            // machine et absorption côté commande).
            return remiseTx.transactional(
                    machine.faireAvancer(mission, StatutLivraison.LIVREE,
                                    parQui, role, "Remise constatée par OTP")
                            .flatMap(livree -> publierStatutCommande(livree, LivraisonStatutEvent.LIVREE)
                                    .then(preuves.marquerValidee(preuve.getId()))
                                    .thenReturn(livree)));
        });
    }

    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Voie PARTENAIRE (PARTNER_MANAGED) : le système du partenaire exécute la
    // remise à la place d'un livreur de la flotte. Même preuve OTP, même plafond,
    // même idempotence ; seule la portée change (mission du partenaire, pas d'un
    // livreur affecté). Rôle LIVREUR (prestataire), acteur « partenaire:<id> ».
    // ------------------------------------------------------------------

    /** Le partenaire part en livraison : commande prévenue (EXPEDIEE) + OTP émis vers l'acheteur. 404 hors périmètre. */
    @Transactional
    public Mono<Livraison> demarrerLivraisonPartenaire(UUID deliveryId, UUID partenaireId) {
        String parQui = "partenaire:" + partenaireId;
        return chargerEnPorteePartenaire(deliveryId, partenaireId)
                .flatMap(mission -> machine.faireAvancer(mission, StatutLivraison.EN_LIVRAISON,
                        parQui, RoleDeTransition.LIVREUR, "Départ en livraison"))
                .flatMap(mission -> publierStatutCommande(mission, LivraisonStatutEvent.EN_LIVRAISON)
                        .thenReturn(mission))
                .flatMap(this::emettreEtEnvoyer);
    }

    /** Le partenaire fait renvoyer le code à l'acheteur. 404 hors périmètre. */
    @Transactional
    public Mono<Livraison> renvoyerCodePartenaire(UUID deliveryId, UUID partenaireId) {
        return chargerEnPorteePartenaire(deliveryId, partenaireId)
                .flatMap(mission -> mission.getStatut() == StatutLivraison.EN_LIVRAISON
                        ? emettreEtEnvoyer(mission)
                        : Mono.error(DeliveryException.conflit(
                                "Renvoi impossible : la mission n'est pas en livraison")));
    }

    /**
     * Le partenaire saisit le code dicté par l'acheteur : si correct, la mission
     * passe {@code LIVREE}. 404 hors périmètre. NON {@code @Transactional} pour la
     * même raison que {@link #verifierEtRemettre} (la tentative doit s'engager même
     * sur un code faux).
     */
    public Mono<Livraison> verifierEtRemettrePartenaire(UUID deliveryId, String codeSaisi,
                                                        UUID partenaireId) {
        String parQui = "partenaire:" + partenaireId;
        return chargerEnPorteePartenaire(deliveryId, partenaireId).flatMap(mission -> {
            if (mission.getStatut() == StatutLivraison.LIVREE) {
                return Mono.just(mission);
            }
            if (mission.getStatut() != StatutLivraison.EN_LIVRAISON) {
                return Mono.error(DeliveryException.conflit(
                        "Remise impossible : statut " + mission.getStatut()));
            }
            return preuves.findByDeliveryIdAndType(deliveryId, TypePreuve.OTP)
                    .switchIfEmpty(Mono.error(DeliveryException.conflit("Aucun code de remise émis")))
                    .flatMap(preuve -> verifier(mission, preuve, codeSaisi, parQui, RoleDeTransition.LIVREUR));
        });
    }

    /**
     * Charge la mission et vérifie qu'elle est bien confiée à CE partenaire. 404
     * sinon (IDOR : on ne confirme pas l'existence d'une mission qu'on ne porte
     * pas). Pendant de {@link #chargerEnPortee} pour la voie partenaire.
     */
    private Mono<Livraison> chargerEnPorteePartenaire(UUID deliveryId, UUID partenaireId) {
        return charger(deliveryId).flatMap(mission ->
                mission.getPartenaireId() != null && mission.getPartenaireId().equals(partenaireId)
                        ? Mono.just(mission)
                        : Mono.error(DeliveryException.introuvable()));
    }

    private Mono<Livraison> charger(UUID deliveryId) {
        return livraisons.findById(deliveryId)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    /**
     * Charge la mission ET vérifie que l'appelant est en droit d'agir dessus.
     *
     * <p>Défense en profondeur : la machine contrôle déjà le RÔLE autorisé par
     * transition, mais pas que CE livreur est bien celui affecté à CETTE mission.
     * Sans ce contrôle, un livreur pourrait saisir l'OTP (ou forcer un renvoi) sur
     * la course d'un autre. On renvoie 404 hors périmètre (règle IDOR : ne pas
     * révéler l'existence d'une mission qu'on ne porte pas). L'admin passe partout.
     */
    private Mono<Livraison> chargerEnPortee(UUID deliveryId, String parQui, RoleDeTransition role) {
        return charger(deliveryId).flatMap(mission -> {
            if (role == RoleDeTransition.ADMIN) {
                return Mono.just(mission);
            }
            if (role == RoleDeTransition.LIVREUR && mission.getLivreurId() != null) {
                return livreurs.findById(mission.getLivreurId())
                        .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                        .flatMap(l -> parQui != null && parQui.equals(l.getAuthUserId())
                                ? Mono.just(mission)
                                : Mono.error(DeliveryException.introuvable()));
            }
            // Mission non encore affectée, ou rôle sans titre à agir : 404.
            return Mono.error(DeliveryException.introuvable());
        });
    }

    /**
     * Écrit dans l'OUTBOX le changement de statut de livraison qui doit FAIRE
     * AVANCER LA COMMANDE (contrat {@link LivraisonTopics#LIVRAISON_STATUT}).
     *
     * <p>L'écriture se fait dans la transaction courante quand il y en a une (cas
     * {@code EN_LIVRAISON}, méthodes {@code @Transactional}) : l'événement n'existe
     * donc que si le changement d'état a bien été engagé. Le relais
     * ({@code OutboxRelay}) le publie ensuite sur Kafka ; order le consomme et fait
     * passer la commande à l'état correspondant. order est idempotent (le verrou
     * optimiste de la transition absorbe un éventuel rejeu).
     *
     * <p>Une mission sans commande rattachée (cas limite) n'a rien à faire
     * avancer : on n'écrit alors aucune ligne.
     */
    private Mono<Void> publierStatutCommande(Livraison mission, String statut) {
        if (mission.getCommandeId() == null) {
            log.warn("Livraison {} sans commande : statut {} non propagé",
                    mission.getReferenceUnique(), statut);
            return Mono.empty();
        }
        return Mono.fromCallable(() -> {
            LivraisonStatutEvent evt = new LivraisonStatutEvent(
                    mission.getCommandeId().toString(),
                    mission.getId().toString(),
                    statut,
                    Instant.now());
            OutboxMessage msg = new OutboxMessage();
            msg.setAggregateType("livraison");
            msg.setAggregateId(mission.getId());
            msg.setTypeEvenement("livraison.statut." + statut);
            msg.setTopic(LivraisonTopics.LIVRAISON_STATUT);
            msg.setCle(mission.getCommandeId().toString());
            msg.setPayload(objectMapper.writeValueAsString(evt));
            msg.preparerAvantEcriture();
            return msg;
        }).flatMap(outbox::save).then();
    }

    /** Tire un code, n'en persiste que l'empreinte, et l'envoie best-effort. */
    private Mono<Livraison> emettreEtEnvoyer(Livraison mission) {
        String code = genererCode();
        return persisterEmpreinte(mission.getId(), empreinte(code))
                .then(publier(mission, code))
                .thenReturn(mission);
    }

    /**
     * Crée la preuve OTP, ou renouvelle celle qui existe (renvoi).
     *
     * <p>Le compteur de tentatives n'est PAS remis à zéro au renvoi : il est un
     * budget PAR LIVRAISON, non par code. Sinon un renvoi suffirait à réarmer le
     * plafond anti-forçage et à tenter indéfiniment. Une nouvelle preuve part à 0
     * (valeur par défaut de l'entité) ; une preuve renouvelée conserve son compte.
     */
    private Mono<Preuve> persisterEmpreinte(UUID deliveryId, String empreinte) {
        return preuves.findByDeliveryIdAndType(deliveryId, TypePreuve.OTP)
                .defaultIfEmpty(nouvellePreuve(deliveryId))
                .flatMap(preuve -> {
                    preuve.setCodeHash(empreinte);
                    preuve.setExpireLe(LocalDateTime.now().plusMinutes(ttlMinutes));
                    preuve.setValidee(false);
                    preuve.setValideeLe(null);
                    preuve.preparerAvantEcriture();
                    return preuves.save(preuve);
                });
    }

    private Preuve nouvellePreuve(UUID deliveryId) {
        Preuve p = new Preuve();
        p.setDeliveryId(deliveryId);
        p.setType(TypePreuve.OTP);
        // Aucun setId : l'identifiant est produit par la base (voir BaseEntity).
        return p;
    }

    private Mono<Void> publier(Livraison mission, String code) {
        if (mission.getAuthUserId() == null) {
            log.warn("Livraison {} sans acheteur : OTP non envoyé", mission.getReferenceUnique());
            return Mono.empty();
        }
        DemandeDeNotification demande = DemandeDeNotification.critique(
                mission.getAuthUserId(), MODELE_OTP,
                Map.of("code", code, "reference", mission.getReferenceUnique()), EMETTEUR);
        return notifications.publier(demande);
    }

    private String genererCode() {
        int bornes = (int) Math.pow(10, longueur);
        int n = aleatoire.nextInt(bornes);
        return String.format("%0" + longueur + "d", n);
    }

    /** Empreinte SHA-256 hexadécimale. Opération CPU, non bloquante. */
    private String empreinte(String valeur) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(valeur.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 est garanti par la plateforme : si absent, c'est fatal.
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
