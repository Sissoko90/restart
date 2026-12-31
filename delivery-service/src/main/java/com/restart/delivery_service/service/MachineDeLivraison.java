package com.restart.delivery_service.service;

import com.restart.delivery_service.entities.Livraison;
import com.restart.delivery_service.entities.TransitionLivraison;
import com.restart.delivery_service.enums.RoleDeTransition;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.TransitionLivraisonRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.UUID;

/**
 * L'unique applicateur de transitions de livraison.
 *
 * <h2>Trois gestes qui ne doivent jamais se séparer</h2>
 *
 * Vérifier qu'une transition est légale, l'écrire, l'inscrire au registre.
 * Dispersés dans les services, ces trois gestes finissent par se désaccorder :
 * un chemin oublie le registre, un autre la vérification. Ils vivent donc ici —
 * même discipline que {@code order-service.MachineDeCommande}.
 *
 * <h2>Le verrou est OPTIMISTE, dans le WHERE</h2>
 *
 * {@code changerStatut} porte {@code WHERE statut = :attendu}. Deux appels
 * concurrents se présentent avec le même état attendu, un seul le trouve encore ;
 * le second reçoit 0 ligne et échoue franchement. Lire-vérifier-écrire laisserait
 * une fenêtre qui, sur une livraison, suffit à collecter ou à régler deux fois.
 *
 * <h2>Le registre est écrit DANS la même transaction</h2>
 *
 * Une transition sans sa ligne d'historique est une transition que SanKadi ne
 * peut pas prouver — et c'est l'arbitre quand le livreur affirme avoir remis et
 * l'acheteur n'avoir rien reçu.
 *
 * <h2>L'acteur est autorisé PAR transition</h2>
 *
 * Le rôle exercé est vérifié ici, pas seulement au contrôleur : un livreur ne
 * clôt pas, la boutique ne remet pas. La règle vit à côté de la machine.
 *
 * <h2>La position temps réel meurt avec la course</h2>
 *
 * Une position (Redis, P3) n'existe que tant que le suivi est pertinent (de
 * l'affectation à la remise). Toute transition passe par ici : c'est donc le
 * seul endroit qui sait qu'une mission vient de QUITTER le suivi (livrée,
 * échouée, annulée, réaffectée). On y purge alors la position — pas dans quatre
 * services qui finiraient par diverger. La purge est au BEST-EFFORT (le TTL la
 * ramasse de toute façon) : elle ne doit jamais faire échouer la transition
 * elle-même, qui, elle, est l'écriture qui compte.
 */
@Component
public class MachineDeLivraison {

    private static final Logger log = LoggerFactory.getLogger(MachineDeLivraison.class);

    private final LivraisonRepository livraisons;
    private final LivreurRepository livreurs;
    private final TransitionLivraisonRepository historique;
    private final SuiviService suivi;
    private final NotificationDeJalon jalons;

    public MachineDeLivraison(LivraisonRepository livraisons,
                              LivreurRepository livreurs,
                              TransitionLivraisonRepository historique,
                              SuiviService suivi,
                              NotificationDeJalon jalons) {
        this.livraisons = livraisons;
        this.livreurs = livreurs;
        this.historique = historique;
        this.suivi = suivi;
        this.jalons = jalons;
    }

    /**
     * Fait avancer une livraison, ou échoue.
     *
     * @param livraison telle qu'elle a été lue : son statut sert d'état attendu
     * @param vers      l'état cible
     * @param parQui    le {@code sub} de l'auteur, ou un libellé pour le balayeur
     * @param role      à quel titre (compte autant que l'identité)
     * @param motif     facultatif, indispensable sur une annulation / un échec
     * @return la livraison rechargée, avec son nouvel état ; absorbée si elle y
     *         est déjà (idempotence des événements rejoués)
     */
    @Transactional
    public Mono<Livraison> faireAvancer(Livraison livraison, StatutLivraison vers,
                                        String parQui, RoleDeTransition role, String motif) {
        StatutLivraison depuis = livraison.getStatut();

        // Idempotence : un événement rejoué (re-livraison Kafka, double clic du
        // livreur) qui demande l'état déjà atteint est ABSORBÉ, pas refusé.
        if (depuis == vers) {
            return Mono.just(livraison);
        }

        // La légalité est demandée à l'ÉNUMÉRATION, qui détient la machine.
        if (!depuis.peutAllerVers(vers)) {
            return Mono.error(DeliveryException.transitionRefusee(depuis.name(), vers.name()));
        }

        // L'acteur est-il en droit de demander CETTE transition ?
        if (!rolesAutorises(vers).contains(role)) {
            return Mono.error(DeliveryException.acteurNonAutorise(
                    role.name(), depuis.name() + "→" + vers.name()));
        }

        return livraisons.changerStatut(livraison.getId(), depuis, vers, motif)
                .flatMap(lignes -> {
                    if (lignes == 0) {
                        // L'état a changé entre la lecture et l'écriture : une
                        // course, pas une erreur de requête. L'appelant relit.
                        log.info("Transition {}→{} perdue sur la livraison {} : état changé",
                                depuis, vers, livraison.getId());
                        return Mono.error(
                                DeliveryException.transitionRefusee(depuis.name(), vers.name()));
                    }
                    return inscrireAuRegistre(livraison.getId(), depuis, vers, parQui, role, motif)
                            .then(libererChargeSiSortieDeMission(depuis, vers, livraison))
                            .then(livraisons.findById(livraison.getId()))
                            .switchIfEmpty(Mono.error(DeliveryException.introuvable()))
                            .flatMap(rechargee -> effetsApresTransition(depuis, vers, rechargee)
                                    .thenReturn(rechargee));
                });
    }

    /**
     * Les effets de bord d'une transition REUSSIE, tous best-effort : ils ne
     * doivent jamais faire echouer la transition, qui, elle, est deja ecrite. La
     * purge d'abord (la position n'a plus d'objet), puis le jalon (l'acheteur est
     * prevenu). Ces effets ne sont pas transactionnels — Redis et Kafka ne
     * participent pas au verrou R2DBC — et c'est voulu : une notification differee
     * ou une position survivant a son TTL sont des incidents mineurs, pas des
     * raisons de perdre une transition d'etat.
     */
    private Mono<Void> effetsApresTransition(StatutLivraison depuis, StatutLivraison vers,
                                             Livraison rechargee) {
        return purgerSiSuiviTermine(depuis, vers, rechargee.getId())
                .then(jalons.surTransition(vers, rechargee))
                // Garde de dernier recours : la transition est deja ecrite, aucun
                // effet de bord ne doit la faire echouer apres coup, meme si un
                // collaborateur manquait a sa discipline best-effort.
                .onErrorResume(e -> {
                    log.warn("Effet post-transition {}->{} echoue pour {} : {}",
                            depuis, vers, rechargee.getId(), e.getClass().getSimpleName());
                    return Mono.empty();
                });
    }

    /**
     * Purge la position temps réel quand la transition fait SORTIR la mission du
     * suivi (p.ex. {@code EN_LIVRAISON→LIVREE}, {@code AFFECTEE→ANNULEE}). Rien à
     * faire tant qu'on reste dans le suivi, ni pour les états qui n'y sont jamais
     * entrés. Best-effort : une erreur Redis est journalisée et avalée — le TTL
     * de la position garantit le ramassage, et une transition réussie ne doit pas
     * être perdue pour un nettoyage accessoire.
     */
    private Mono<Void> purgerSiSuiviTermine(StatutLivraison depuis, StatutLivraison vers, UUID id) {
        if (!(depuis.suiviPertinent() && !vers.suiviPertinent())) {
            return Mono.empty();
        }
        // D'abord FIGER la fin de la piste durable (dernier point connu), PUIS
        // purger le direct Redis. L'ordre compte : la clôture lit la dernière
        // position, que la purge efface. Les deux sont best-effort et
        // indépendants — un échec de l'archivage ne doit pas empêcher la purge, ni
        // l'inverse, et aucun ne doit faire perdre la transition déjà écrite.
        return suivi.archiverCloture(id)
                .onErrorResume(e -> {
                    log.warn("Archivage de clôture de la piste échoué pour {} ({}→{}) : {}",
                            id, depuis, vers, e.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then(suivi.purger(id)
                        .onErrorResume(e -> {
                            log.warn("Purge de la position échouée pour {} ({}→{}) : {}",
                                    id, depuis, vers, e.getMessage());
                            return Mono.empty();
                        }));
    }

    /**
     * Libère UNE unité de charge du livreur quand la mission QUITTE le suivi
     * (livrée, échouée, annulée, réaffectée) : décrément symétrique de l'incrément
     * posé à l'acceptation ({@code DispatchService.ajusterChargeSiLivreur}). Sans
     * lui, {@code charge_courante} ne ferait que croître — un livreur finirait par
     * paraître saturé à vie et sortirait du dispatch auto. Écriture transactionnelle
     * (dans la même transition), plancher à zéro garanti par {@code ajusterCharge}.
     *
     * <p>Ne s'applique que si la mission SORT effectivement du suivi
     * ({@code depuis.suiviPertinent() && !vers.suiviPertinent()}) et porte un
     * livreur. Entrer dans le suivi (acceptation) incrémente ailleurs ; rester
     * dedans (collecte, départ) ne touche à rien.
     */
    private Mono<Void> libererChargeSiSortieDeMission(StatutLivraison depuis, StatutLivraison vers,
                                                      Livraison avant) {
        if (depuis.suiviPertinent() && !vers.suiviPertinent() && avant.getLivreurId() != null) {
            return livreurs.ajusterCharge(avant.getLivreurId(), -1).then();
        }
        return Mono.empty();
    }

    /**
     * L'inscription de CRÉATION, dont l'état précédent est nul. Distinct de
     * {@link #faireAvancer} : pas de transition à vérifier, mais le registre doit
     * commencer par l'arrivée de la mission.
     */
    public Mono<Void> inscrireLaCreation(UUID livraisonId, String parQui) {
        return inscrireAuRegistre(livraisonId, null, StatutLivraison.CREEE,
                parQui, RoleDeTransition.SYSTEME, null).then();
    }

    /** Qui peut demander d'atteindre cet état. */
    private Set<RoleDeTransition> rolesAutorises(StatutLivraison vers) {
        return switch (vers) {
            case DEVIS -> Set.of(RoleDeTransition.SYSTEME, RoleDeTransition.ADMIN);
            case CONFIRMEE -> Set.of(RoleDeTransition.SYSTEME, RoleDeTransition.ADMIN);
            case PRETE_RETRAIT -> Set.of(RoleDeTransition.BOUTIQUE, RoleDeTransition.ADMIN,
                    RoleDeTransition.SYSTEME);
            case AFFECTEE -> Set.of(RoleDeTransition.LIVREUR, RoleDeTransition.ADMIN,
                    RoleDeTransition.SYSTEME);
            case COLLECTEE, EN_LIVRAISON, ECHOUEE ->
                    Set.of(RoleDeTransition.LIVREUR, RoleDeTransition.ADMIN);
            // LIVREE n'est atteint qu'après vérification de la preuve (OTP) :
            // le livreur la déclenche, l'admin peut forcer sur litige.
            case LIVREE -> Set.of(RoleDeTransition.LIVREUR, RoleDeTransition.ADMIN);
            case CLOTUREE -> Set.of(RoleDeTransition.SYSTEME, RoleDeTransition.ADMIN);
            case ANNULEE -> Set.of(RoleDeTransition.ADMIN, RoleDeTransition.SYSTEME);
            case RETOUR -> Set.of(RoleDeTransition.LIVREUR, RoleDeTransition.ADMIN,
                    RoleDeTransition.SYSTEME);
            case CREEE -> Set.of(RoleDeTransition.SYSTEME);
        };
    }

    private Mono<TransitionLivraison> inscrireAuRegistre(
            UUID livraisonId, StatutLivraison depuis, StatutLivraison vers,
            String parQui, RoleDeTransition role, String motif) {

        TransitionLivraison transition = new TransitionLivraison();
        transition.setDeliveryId(livraisonId);
        transition.setDeStatut(depuis);
        transition.setVersStatut(vers);
        transition.setParQui(parQui);
        transition.setRole(role);
        transition.setMotif(motif);
        transition.preparerAvantEcriture();
        // Aucun setId : l'identifiant est produit par la base. Le poser ferait
        // émettre un UPDATE pour une ligne jamais insérée (save sans effet).
        return historique.save(transition);
    }
}
