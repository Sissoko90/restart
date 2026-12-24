package com.restart.notification_service.service.impl;

import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.CompteRenduDeRemise;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.notification_service.client.DisponibiliteDesCanaux;
import com.restart.notification_service.entities.Notification;
import com.restart.notification_service.entities.RemiseParCanal;
import com.restart.notification_service.metrics.NotificationMetrics;
import com.restart.notification_service.repositories.NotificationRepository;
import com.restart.notification_service.repositories.RemiseParCanalRepository;
import com.restart.notification_service.service.CalculateurDeLien;
import com.restart.notification_service.service.CanalDeRemise;
import com.restart.notification_service.service.IServiceDeNotification;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Orchestration : enregistrer, rendre, remettre, rendre compte.
 *
 * <h2>L'ordre des etapes porte la robustesse</h2>
 *
 * La notification est enregistree <b>avant</b> toute tentative de remise. Deux
 * consequences voulues :
 *
 * <ul>
 *   <li>la boite de reception contient la notification meme si tous les canaux
 *       echouent — rien n'est jamais perdu ;</li>
 *   <li>son identifiant existe, donc les canaux WebSocket et push peuvent le
 *       porter, et le client sait quoi marquer lu.</li>
 * </ul>
 *
 * <h2>La politique de repli depend de l'urgence</h2>
 *
 * <ul>
 *   <li>{@code INFORMATION} : un seul canal essaye. Une information de confort
 *       ne justifie pas de reveiller un telephone parce qu'un onglet etait
 *       ferme.</li>
 *   <li>{@code NORMALE} : on s'arrete au premier canal qui aboutit.</li>
 *   <li>{@code CRITIQUE} : TOUS les canaux sont essayes, meme apres un succes.
 *       Une alerte de securite doit laisser une trace que l'attaquant ne peut
 *       pas effacer en fermant un onglet, donc le courriel part meme si le
 *       WebSocket a abouti.</li>
 * </ul>
 *
 * <h2>Les canaux sont essayes en SEQUENCE</h2>
 *
 * {@code concatMap} et non {@code flatMap} : l'ordre des canaux exprime une
 * priorite, et le repli « s'arreter au premier succes » n'a de sens que si les
 * tentatives sont ordonnees. En parallele, les quatre partiraient avant qu'on
 * sache si le premier a suffi.
 */
@Service
public class ServiceDeNotificationImpl implements IServiceDeNotification {

    private static final Logger log = LoggerFactory.getLogger(ServiceDeNotificationImpl.class);

    /**
     * Destinataire SPÉCIAL : « diffuser à tous les administrateurs ». Un service
     * publie une demande avec ce destinataire, et on la détend en une remise par
     * compte admin (résolus auprès d'auth-service).
     */
    public static final String DESTINATAIRE_ADMINS = "role:ADMIN";

    private final NotificationRepository notifications;
    private final RemiseParCanalRepository remises;
    private final MoteurDeModeles moteur;
    private final ResolveurDeCoordonnees resolveur;
    private final DisponibiliteDesCanaux disponibilite;
    private final NotificationMetrics metriques;
    private final ObjectMapper json;
    private final com.restart.notification_service.client.ClientComptesAdmin comptesAdmin;

    /**
     * Les canaux, indexes par leur enum.
     *
     * <p>Spring injecte TOUTES les implementations : ajouter un canal est
     * ajouter une classe, sans {@code switch} a mettre a jour. Un
     * {@code switch} oublie n'echoue pas, il ignore le canal — exactement le
     * genre de defaut silencieux que ce depot traque.
     */
    private final Map<CanalDeNotification, CanalDeRemise> canaux =
            new EnumMap<>(CanalDeNotification.class);

    public ServiceDeNotificationImpl(NotificationRepository notifications,
                                     RemiseParCanalRepository remises,
                                     MoteurDeModeles moteur,
                                     ResolveurDeCoordonnees resolveur,
                                     DisponibiliteDesCanaux disponibilite,
                                     NotificationMetrics metriques,
                                     ObjectMapper json,
                                     com.restart.notification_service.client.ClientComptesAdmin comptesAdmin,
                                     List<CanalDeRemise> canauxDisponibles) {
        this.notifications = notifications;
        this.remises = remises;
        this.moteur = moteur;
        this.resolveur = resolveur;
        this.disponibilite = disponibilite;
        this.metriques = metriques;
        this.json = json;
        this.comptesAdmin = comptesAdmin;
        canauxDisponibles.forEach(c -> this.canaux.put(c.canal(), c));
        log.info("Canaux de remise enregistres : {}", this.canaux.keySet());
    }

    @Override
    public Mono<CompteRenduDeRemise> traiter(DemandeDeNotification demande) {
        metriques.demandeRecue(demande.serviceEmetteur());

        // DIFFUSION À L'ADMINISTRATION : le destinataire « role:ADMIN » n'est pas
        // un compte, c'est une consigne. On résout la liste des admins puis on
        // remet à chacun une COPIE (nouvel identifiant de demande, sinon le
        // contrôle de doublon n'en retiendrait qu'une seule).
        if (DESTINATAIRE_ADMINS.equalsIgnoreCase(demande.destinataireId())) {
            return diffuserAuxAdmins(demande);
        }

        var chrono = metriques.demarrerChrono();

        return validee(demande)
                .flatMap(valide -> notifications.parDemandeId(demande.demandeId())
                        // DEJA TRAITEE : Kafka garantit « au moins une fois », donc
                        // un meme message revient apres un redemarrage ou un
                        // reequilibrage de groupe. Sans ce controle, l'utilisateur
                        // verrait la notification en double et un code de
                        // verification partirait deux fois.
                        .map(dejaVue -> {
                            metriques.rejet("doublon");
                            log.debug("Demande deja traitee, ignoree");
                            return new CompteRenduDeRemise(demande.demandeId(),
                                    List.of(), true, Instant.now());
                        })
                        .switchIfEmpty(Mono.defer(() -> enregistrerPuisRemettre(demande))))
                .doFinally(fin -> metriques.arreterChrono(chrono));
    }

    /**
     * Détend une demande « role:ADMIN » en une remise par compte administrateur.
     * Chaque copie reçoit un nouvel identifiant de demande (le contrôle de
     * doublon se fait par identifiant). Best-effort sur la résolution : aucun
     * admin résolu = aucune remise, et non une erreur.
     */
    private Mono<CompteRenduDeRemise> diffuserAuxAdmins(DemandeDeNotification demande) {
        return comptesAdmin.idsDesAdmins()
                .flatMapMany(reactor.core.publisher.Flux::fromIterable)
                .concatMap(id -> traiter(copiePour(demande, id)))
                .then(Mono.fromSupplier(() -> new CompteRenduDeRemise(
                        demande.demandeId(), List.of(), true, Instant.now())));
    }

    /** Une copie de la demande vers un destinataire précis, avec un id neuf. */
    private static DemandeDeNotification copiePour(DemandeDeNotification demande, String destinataireId) {
        return new DemandeDeNotification(
                java.util.UUID.randomUUID(), destinataireId, demande.canaux(), demande.modele(),
                demande.variables(), demande.urgence(), demande.serviceEmetteur(), null, Instant.now());
    }

    /**
     * Les demandes inexploitables sont rejetees AVANT d'ecrire en base.
     *
     * <p>Une demande sans destinataire ou sans canal ne peut rien produire :
     * l'enregistrer creerait une ligne inutile et un compte rendu trompeur.
     */
    private Mono<DemandeDeNotification> validee(DemandeDeNotification demande) {
        if (demande.destinataireId() == null || demande.destinataireId().isBlank()) {
            metriques.rejet("sans-destinataire");
            log.warn("Demande sans destinataire, rejetee");
            return Mono.empty();
        }
        if (demande.canaux() == null || demande.canaux().isEmpty()) {
            metriques.rejet("sans-canal");
            log.warn("Demande sans canal, rejetee");
            return Mono.empty();
        }
        return Mono.just(demande);
    }

    private Mono<CompteRenduDeRemise> enregistrerPuisRemettre(DemandeDeNotification demande) {
        return Mono.fromCallable(() -> json.writeValueAsString(
                        demande.variables() == null ? Map.of() : demande.variables()))
                .onErrorReturn("{}")
                .map(variablesJson -> Notification.depuis(demande, variablesJson))
                .flatMap(notifications::save)
                .flatMap(enregistree -> remettreParCanaux(demande, enregistree))
                // Une panne de base NE DOIT PAS faire disparaitre la demande.
                //
                // On rend un compte rendu d'echec plutot que de signaler une
                // erreur : le consommateur Kafka decide alors de NE PAS
                // acquitter, donc le message est repris. Signaler l'erreur
                // aurait le meme effet, mais l'emetteur n'aurait aucun compte
                // rendu — et c'est lui qui doit savoir.
                .onErrorResume(panne -> {
                    log.error("Traitement impossible : {}", panne.getMessage());
                    return Mono.just(new CompteRenduDeRemise(demande.demandeId(),
                            List.of(new CompteRenduDeRemise.RemiseParCanal(
                                    demande.canaux().get(0),
                                    CompteRenduDeRemise.Etat.ECHOUE,
                                    "persistance : " + panne.getClass().getSimpleName())),
                            false, Instant.now()));
                });
    }

    @Override
    public Mono<CompteRenduDeRemise.Etat> rejouer(java.util.UUID notificationId,
                                                  CanalDeNotification canal) {
        return notifications.findById(notificationId)
                .flatMap(enregistree -> rejouerUnCanal(enregistree, canal));
    }

    private Mono<CompteRenduDeRemise.Etat> rejouerUnCanal(Notification enregistree,
                                                          CanalDeNotification canal) {
        DemandeDeNotification demande = demandeDepuis(enregistree);

        // Les contacts sont RE-resolus, et non repris d'un cache : entre l'echec
        // et le rejeu, l'adresse a pu etre corrigee — c'est souvent la raison
        // meme de l'echec. Rejouer vers l'ancienne adresse reessaierait
        // l'erreur.
        return resolveur.contactsPour(demande)
                .flatMap(coordonnees -> essayer(demande, enregistree, canal, coordonnees))
                .map(RemiseParCanal::getEtat)
                .doOnNext(etat -> metriques.remise(canal, etat));
    }

    /**
     * Reconstruit la demande depuis la ligne enregistree.
     *
     * <p>Le modele et les variables sont conserves en base, pas le texte rendu :
     * un rejeu produit donc le message a jour, dans la langue et la mise en page
     * du jour du rejeu. C'est la raison de ce choix de schema, et c'est ici
     * qu'elle se paie en retour.
     *
     * <p>{@code destinataireDeSecours} est {@code null} : il n'est pas persiste,
     * et il n'a pas a l'etre. Une notification vers une coordonnee directe
     * concerne quelqu'un sans compte — une confirmation d'inscription, une
     * invitation — et ces messages n'ont pas de seconde chance utile : l'adresse
     * venait de l'emetteur, qui la redemandera s'il le faut.
     */
    private DemandeDeNotification demandeDepuis(Notification enregistree) {
        Map<String, String> variables;
        try {
            variables = json.readValue(enregistree.getVariables(),
                    new TypeReference<Map<String, String>>() { });
        } catch (Exception illisible) {
            // Un JSON illisible ne doit pas empecher le rejeu : le modele peut
            // n'avoir aucune variable, ou n'en utiliser aucune de celles-ci. Le
            // moteur refusera de lui-meme si une variable manque.
            log.warn("Variables illisibles pour la notification {} : rejeu sans variables",
                    enregistree.getId());
            variables = Map.of();
        }

        return new DemandeDeNotification(
                enregistree.getDemandeId(),
                enregistree.getDestinataireId(),
                List.of(),
                enregistree.getModele(),
                variables,
                DemandeDeNotification.Urgence.valueOf(enregistree.getUrgence()),
                enregistree.getServiceEmetteur(),
                null,
                enregistree.getCreeeLe().toInstant(java.time.ZoneOffset.UTC));
    }

    private Mono<CompteRenduDeRemise> remettreParCanaux(DemandeDeNotification demande,
                                                        Notification enregistree) {
        // Les contacts sont resolus UNE fois, avant la boucle.
        //
        // Les resoudre dans `essayer` aurait produit un appel a user-service par
        // canal — quatre pour une notification critique. Sur le chemin d'une
        // alerte de securite, c'est quatre fois plus d'occasions qu'une panne de
        // user-service fasse perdre le message.
        return resolveur.contactsPour(demande)
                .flatMap(coordonnees -> remettreParCanaux(demande, enregistree, coordonnees));
    }

    private Mono<CompteRenduDeRemise> remettreParCanaux(
            DemandeDeNotification demande,
            Notification enregistree,
            ResolveurDeCoordonnees.Coordonnees coordonnees) {

        List<CompteRenduDeRemise.RemiseParCanal> journal = new ArrayList<>();
        boolean toutEssayer = demande.urgence() == DemandeDeNotification.Urgence.CRITIQUE;
        boolean unSeulCanal = demande.urgence() == DemandeDeNotification.Urgence.INFORMATION;

        return Flux.fromIterable(demande.canaux())
                .concatMap(canal -> essayer(demande, enregistree, canal, coordonnees)
                        .doOnNext(remise -> {
                            journal.add(remise.versCompteRendu());
                            metriques.remise(remise.getCanal(), remise.getEtat());
                        }))
                // L'arret anticipe : takeUntil et non filter.
                //
                // takeUntil laisse passer l'element qui declenche l'arret, donc
                // le canal qui a abouti figure bien au compte rendu. Un filter
                // l'aurait exclu.
                .takeUntil(remise -> {
                    if (toutEssayer) {
                        return false;
                    }
                    if (unSeulCanal) {
                        return true;
                    }
                    return remise.getEtat() == CompteRenduDeRemise.Etat.REMIS;
                })
                .then(Mono.fromSupplier(() -> {
                    boolean rendu = journal.stream()
                            .anyMatch(r -> r.etat() == CompteRenduDeRemise.Etat.REMIS);

                    // Une CRITIQUE entierement perdue a son propre compteur.
                    //
                    // Une alerte sur « des remises echouent » se declencherait
                    // sur du trafic normal : un WebSocket sans session ouverte,
                    // un canal SMS desactive. Une critique dont AUCUN canal n'a
                    // abouti est d'une autre nature — un code de verification
                    // que personne n'a recu.
                    if (!rendu && toutEssayer) {
                        metriques.critiquePerdue(demande.serviceEmetteur());
                        log.error("Notification CRITIQUE perdue : aucun canal n'a "
                                        + "abouti (modele {}, emetteur {})",
                                demande.modele(), demande.serviceEmetteur());
                    }

                    return new CompteRenduDeRemise(demande.demandeId(),
                            List.copyOf(journal), rendu, Instant.now());
                }));
    }

    private Mono<RemiseParCanal> essayer(DemandeDeNotification demande,
                                         Notification enregistree,
                                         CanalDeNotification canal,
                                         ResolveurDeCoordonnees.Coordonnees coordonnees) {
        CanalDeRemise implementation = canaux.get(canal);
        if (implementation == null) {
            // Un canal demande qu'aucune implementation ne couvre. Le declarer
            // REFUSE le rend visible ; l'ignorer en silence ferait croire a
            // l'emetteur que son canal a ete pris en compte.
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.REFUSE, "canal non implemente");
        }
        if (!implementation.estActif()) {
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.REFUSE, "canal inactif");
        }

        // La DISPONIBILITE decidee par l'administration, distincte de estActif()
        // (« techniquement operationnel ») : un canal que l'administration a
        // coupe ne part pour personne, meme si le canal fonctionne et que la
        // personne l'avait accepte. REFUSE et non ECHOUE : c'est une decision de
        // politique, definitive pour cette notification, pas un incident a
        // rejouer. Verifie AVANT le consentement : inutile de demander la
        // permission d'un canal que la plateforme n'offre pas.
        if (!disponibilite.autorise(canal)) {
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.REFUSE, "canal desactive par l'administration");
        }

        // ECHOUE et non REFUSE, et c'est toute la difference.
        //
        // user-service n'a pas repondu : rien ne dit que cette personne n'a pas
        // d'adresse. La marquer REFUSE la rendrait non reessayable, et chaque
        // incident de user-service perdrait silencieusement des notifications —
        // y compris des alertes de securite.
        //
        // Le controle est ici et non dans les canaux : savoir si un autre
        // service etait joignable n'est pas l'affaire d'un canal de remise, et
        // le poser une fois evite que les trois canaux a coordonnee en portent
        // chacun leur version.
        // La garde porte sur les canaux A COORDONNEE seulement. IN_APP et
        // WEBSOCKET routent sur l'identifiant du porteur : une panne de
        // user-service ne doit pas empecher une notification d'arriver dans la
        // boite de reception, sans quoi un incident chez un voisin coucherait
        // le chemin qui ne depend de personne.
        if (coordonnees != null && coordonnees.indisponible()
                && resolveur.aBesoinDUneCoordonnee(canal)) {
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.ECHOUE, "coordonnees indisponibles");
        }

        // Le consentement est verifie AVANT de rendre le modele, et bien avant
        // d'appeler le canal.
        //
        // REFUSE et non ECHOUE : un refus de la personne est definitif. Un
        // ECHOUE le ferait rejouer par la reprise, c'est-a-dire renvoyer un
        // message a quelqu'un qui vient de dire non — et toutes les trois
        // minutes.
        //
        // La verification est ici et non dans les canaux : elle serait sinon
        // ecrite trois fois, et un canal ajoute plus tard pourrait l'oublier
        // sans que rien ne le signale. C'est la meme raison qui a fait monter
        // AutorisationInterne dans la chaine de securite.
        if (!resolveur.consent(canal, coordonnees)) {
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.REFUSE, "canal refuse par la personne");
        }

        var contenu = moteur.rendre(demande.modele(), canal, demande.variables());
        if (contenu.isEmpty()) {
            return enregistrer(enregistree.getId(), canal,
                    CompteRenduDeRemise.Etat.REFUSE, "modele introuvable");
        }

        var message = new CanalDeRemise.MessageARemettre(
                demande.destinataireId(),
                resolveur.pour(demande, canal, coordonnees),
                contenu.get().sujet(),
                contenu.get().corps(),
                // La variante HTML, ou null. Seul CanalCourriel la lit ; les
                // autres canaux recoivent le champ et l'ignorent, ce qui est
                // preferable a une forme de message par canal.
                contenu.get().corpsHtml(),
                demande.urgence(),
                enregistree.getId(),
                // Où mène le clic sur cette notification (transporté au canal
                // PUSH). Même règle que la boîte REST : calculé au serveur
                // depuis le modèle, une seule source.
                CalculateurDeLien.lienPour(demande.modele(), demande.variables()));

        return implementation.remettre(message)
                // Un canal ne devrait jamais signaler d'erreur ; s'il le fait,
                // on le traite comme une panne au lieu de laisser l'exception
                // interrompre les AUTRES canaux de la meme notification.
                .onErrorResume(imprevu -> {
                    log.error("Canal {} a leve une exception : {}", canal,
                            imprevu.getMessage());
                    return Mono.just(CanalDeRemise.Resultat.echoue(
                            imprevu.getClass().getSimpleName()));
                })
                .flatMap(resultat -> enregistrer(enregistree.getId(), canal,
                        resultat.etat(), resultat.motif()));
    }

    /**
     * Ecrit le sort du canal, en incrementant la ligne existante s'il y en a une.
     *
     * <p>La contrainte d'unicite (notification, canal) l'impose : creer une
     * seconde ligne echouerait. Et c'est aussi ce qui empeche un canal en panne
     * reessaye en boucle de faire grossir la table sans borne.
     */
    private Mono<RemiseParCanal> enregistrer(java.util.UUID notificationId,
                                             CanalDeNotification canal,
                                             CompteRenduDeRemise.Etat etat,
                                             String motif) {
        return remises.parNotificationEtCanal(notificationId, canal.name())
                .map(existante -> existante.dejaEnregistree().nouvelleTentative(etat, motif))
                .defaultIfEmpty(RemiseParCanal.de(notificationId, canal, etat, motif))
                .flatMap(remises::save);
    }
}
