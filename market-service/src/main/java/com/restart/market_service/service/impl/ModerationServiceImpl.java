package com.restart.market_service.service.impl;

import com.restart.market_service.cache.CacheDePortee;
import com.restart.market_service.client.ClientDelivery;
import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.request.DecisionRequest;
import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.DocumentBoutiqueResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.mapper.MarketMapper;
import com.restart.market_service.metrics.MarketMetrics;
import com.restart.market_service.repository.AvisRepository;
import com.restart.market_service.repository.BoutiqueDocumentRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.service.IModerationService;
import com.restart.market_service.service.IProduitService;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Les trois files de moderation.
 *
 * <h2>Chaque decision PREVIENT la personne concernee</h2>
 *
 * Une decision sur une boutique ou sur un article part en courriel au vendeur ;
 * une decision sur un avis part a son AUTEUR. Sans cela, la personne devait
 * revenir voir, et pour un refus elle attendait une reponse deja arrivee, puis
 * redeposait la meme chose.
 *
 * <p>Prevenir l'auteur d'un avis a d'abord ete differe (cela ouvre un echange
 * avec quelqu'un qui n'est client que d'une boutique, pas de la plateforme) ;
 * c'est desormais fait, sur demande explicite.
 *
 * <h2>Le motif est OBLIGATOIRE au refus, et il est RENDU</h2>
 *
 * Verifie ici et non par une annotation : la regle depend du SENS de la
 * decision, et {@code @NotBlank} refuserait aussi les approbations. Un refus
 * sans motif se represente a l'identique et fait deux fois le travail de
 * l'equipe.
 *
 * <h2>Approuver une boutique EVINCE sa portee</h2>
 *
 * Sans cela, le vendeur attendrait l'expiration du cache pour voir ses droits
 * elargis — et conclurait que l'approbation n'a pas pris.
 *
 * <h2>Suspendre n'est pas rejeter</h2>
 *
 * Une boutique suspendue a deja ete approuvee : elle a des articles publies,
 * que la clause de visibilite retire aussitot puisqu'elle exige
 * {@code b.statut = 'APPROUVEE'}. Aucun produit n'est touche, donc lever la
 * suspension les rend tels qu'ils etaient — y compris ceux que le vendeur
 * avait lui-meme desactives.
 */
@Service
public class ModerationServiceImpl implements IModerationService {

    private static final Logger log = LoggerFactory.getLogger(ModerationServiceImpl.class);

    private final BoutiqueRepository boutiques;
    private final BoutiqueDocumentRepository documents;
    private final ProduitRepository produits;
    private final AvisRepository avis;
    private final CacheDePortee cache;
    private final MarketMetrics metriques;
    private final NotificateurDeDecision notificateur;
    private final ClientMedia media;
    private final ClientDelivery delivery;
    private final IProduitService produitService;
    private final com.restart.market_service.client.ClientAudit audit;

    public ModerationServiceImpl(BoutiqueRepository boutiques, BoutiqueDocumentRepository documents,
                                 ProduitRepository produits,
                                 AvisRepository avis, CacheDePortee cache,
                                 MarketMetrics metriques,
                                 NotificateurDeDecision notificateur, ClientMedia media,
                                 ClientDelivery delivery,
                                 IProduitService produitService,
                                 com.restart.market_service.client.ClientAudit audit) {
        this.boutiques = boutiques;
        this.documents = documents;
        this.produits = produits;
        this.avis = avis;
        this.cache = cache;
        this.metriques = metriques;
        this.notificateur = notificateur;
        this.media = media;
        this.delivery = delivery;
        this.produitService = produitService;
        this.audit = audit;
    }

    /** Détails lisibles d'une décision de modération, pour le journal d'audit. */
    private static String detailsAudit(DecisionRequest decision) {
        String motif = decision.motif() == null || decision.motif().isBlank()
                ? "" : " — " + decision.motif();
        return decision.sens().name() + motif;
    }

    @Override
    public Flux<BoutiqueResponse> boutiquesAModerer(int page, int taille) {
        return boutiques.aModerer(taille, page * taille).map(MarketMapper::versReponse);
    }

    @Override
    public Flux<BoutiqueResponse> boutiquesPourAdmin(StatutBoutique statut, String q,
                                                     boolean recent, int page, int taille) {
        // `statut` -> nom de l'enum (colonne varchar), ou null pour tous.
        // `q` -> motif ILIKE echappe et entoure de %, ou null. On reutilise
        // l'echappement eprouve des recherches produit (meme moteur, meme regle).
        // `recent` -> plus recentes d'abord (defaut) ou plus anciennes.
        return boutiques.pourAdmin(
                statut == null ? null : statut.name(),
                ProduitServiceImpl.motifDeRecherche(q),
                recent,
                taille, page * taille)
                .map(MarketMapper::versReponse)
                // Signer les logos/couvertures de la page en UN appel, pour que la
                // carte d'administration montre l'image comme la vitrine.
                .collectList()
                .flatMap(liste -> ImagesBoutique.signer(media, liste))
                .flatMapMany(Flux::fromIterable);
    }

    @Override
    public Flux<DocumentBoutiqueResponse> documentsDeLaBoutique(UUID boutiqueId) {
        // Le dossier : chaque piece, avec un lien SIGNE de previsualisation.
        // Un seul appel a media-service pour tous les documentId (il en absout
        // ceux qu'il ne peut signer : l'entree manque alors de la carte, et
        // l'url est nulle — l'ecran montre « non previsualisable »).
        return documents.findByBoutiqueId(boutiqueId)
                .collectList()
                .flatMapMany(pieces -> {
                    if (pieces.isEmpty()) return Flux.empty();
                    return media.liensSignes(pieces.stream().map(p -> p.getDocumentId()).toList())
                            .defaultIfEmpty(Map.of())
                            .flatMapMany(liens -> Flux.fromIterable(pieces)
                                    .map(p -> new DocumentBoutiqueResponse(
                                            p.getType(), p.getDocumentId(),
                                            liens.get(p.getDocumentId()))));
                });
    }

    @Override
    public Mono<Void> supprimerBoutique(String moderateurId, UUID boutiqueId) {
        // Suppression DEFINITIVE. Les articles, variantes, photos,
        // caracteristiques et pieces partent par cascade FK (ON DELETE CASCADE,
        // schema V1). On evince la portee du proprietaire APRES la suppression :
        // la boutique n'existant plus, son recalcul rendra la portee la plus
        // etroite. Les commandes passees gardent leur copie figee.
        return boutiques.findById(boutiqueId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> boutiques.deleteById(boutiqueId)
                        .then(cache.evincer(boutique.getAuthUserId()))
                        .doOnSuccess(v -> log.info("Boutique {} SUPPRIMEE par {}",
                                boutiqueId, moderateurId)));
    }

    @Override
    public Mono<Void> supprimerProduit(String moderateurId, UUID produitId) {
        // Suppression DEFINITIVE. Photos, variantes, caracteristiques, points-cles
        // et mouvements de stock partent par cascade FK (ON DELETE CASCADE). Les
        // commandes passees gardent leur copie figee (chez order-service).
        return produits.findById(produitId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(produit -> produits.deleteById(produitId)
                        .doOnSuccess(v -> log.info("Produit {} SUPPRIME par {}",
                                produitId, moderateurId)));
    }

    @Override
    public Mono<BoutiqueResponse> deciderBoutique(String moderateurId, UUID boutiqueId,
                                                  DecisionRequest decision) {
        exigerUnMotif(decision);
        return boutiques.findById(boutiqueId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> appliquer(boutique, moderateurId, decision))
                .flatMap(boutique -> boutiques.save(boutique)
                        // L'eviction suit l'ECRITURE, jamais l'inverse : evincer
                        // d'abord laisserait une fenetre ou une requete
                        // concurrente recalculerait l'ancienne portee et la
                        // remettrait en cache.
                        .flatMap(sauvee -> cache.evincer(sauvee.getAuthUserId())
                                .thenReturn(sauvee)))
                // La notification suit l'ecriture, et NE PEUT PAS la faire
                // echouer : la decision est deja en base.
                //
                // L'onErrorResume est ici ET dans NotificateurDeDecision, et ce
                // n'est pas une redondance inutile : le notificateur avale les
                // erreurs de SA chaine, celui-ci couvre ce qui echapperait
                // avant — une dependance non injectee, une exception levee de
                // façon synchrone. La garantie est ecrite a l'endroit ou elle
                // est promise.
                .flatMap(sauvee -> notifier(notificateur.boutique(
                        sauvee.getAuthUserId(), sauvee.getNom(), sens(decision),
                        decision.motif())).thenReturn(sauvee))
                .doOnNext(sauvee -> {
                    metriques.decisionDeModeration("boutique", decision.sens().name());
                    log.info("Boutique {} : {} par {}", sauvee.getId(),
                            sauvee.getStatut(), moderateurId);
                })
                // JOURNAL D'AUDIT : qui a décidé quoi sur cette boutique.
                // Best-effort (ClientAudit avale ses erreurs).
                .flatMap(sauvee -> audit.consignerModeration(moderateurId, "BOUTIQUE",
                        sauvee.getId().toString(), detailsAudit(decision)).thenReturn(sauvee))
                .map(MarketMapper::versReponse);
    }

    private Mono<Boutique> appliquer(Boutique boutique, String moderateurId,
                                     DecisionRequest decision) {
        StatutBoutique cible = switch (decision.sens()) {
            case APPROUVER -> StatutBoutique.APPROUVEE;
            case REJETER -> StatutBoutique.REJETEE;
            case SUSPENDRE -> StatutBoutique.SUSPENDUE;
        };
        if (cible == StatutBoutique.SUSPENDUE
                && boutique.getStatut() != StatutBoutique.APPROUVEE) {
            return Mono.error(RefusExplique.etatIncompatible(
                    "Seule une boutique approuvee peut etre suspendue. Celle-ci est "
                            + boutique.getStatut() + "."));
        }
        // GARDE-FOU BIDIRECTIONNEL, recontrole a la TRANSITION PRIVILEGIEE : un
        // compte devenu partenaire logistique entre le depot de la boutique et son
        // approbation ne doit pas franchir l'approbation. Ferme la fenetre TOCTOU
        // (depot boutique et depot adhesion concurrents) du cote qui ACTIVE.
        // delivery injoignable -> 503 (fail-closed, cf. ClientDelivery).
        Mono<Void> gardePartenaire = cible == StatutBoutique.APPROUVEE
                ? delivery.estPartenaireLogistique(boutique.getAuthUserId()).flatMap(estPartenaire ->
                        Boolean.TRUE.equals(estPartenaire)
                                ? Mono.<Void>error(RefusExplique.etatIncompatible(
                                        "Ce compte est un partenaire logistique : sa boutique ne "
                                                + "peut pas etre approuvee. Les deux roles sont separes."))
                                : Mono.empty())
                : Mono.empty();
        return gardePartenaire.then(Mono.fromCallable(() -> {
            boutique.setStatut(cible);
            boutique.setMotifDecision(decision.motif());
            boutique.setDecidePar(moderateurId);
            boutique.setDecideLe(LocalDateTime.now());
            return boutique;
        }));
    }

    @Override
    public Flux<ProduitResponse> produitsAModerer(boolean recent, int page, int taille) {
        // La file de moderation est ENRICHIE : photos signees, variantes,
        // caracteristiques et points-cles. Le moderateur juge ce qui sera
        // publie — il lui faut les images et les textes sous les yeux, pas une
        // vue sobre. Le cout (un appel groupe a media-service par lot) est
        // justifie sur un ecran que seuls les moderateurs ouvrent, et borne par
        // la taille de page. Meme moteur que la fiche publique.
        return produits.aModerer(recent, taille, page * taille)
                .collectList()
                .flatMap(produitService::enrichirPourModeration)
                .flatMapMany(Flux::fromIterable);
    }

    @Override
    public Flux<ProduitResponse> produitsPourAdmin(StatutModeration statut, String q, UUID boutiqueId,
                                                   boolean recent, int page, int taille) {
        // Meme enrichissement que la file d'attente, mais filtrable par statut
        // (null = tous), boutique (null = toutes) et recherche. C'est ce qui
        // permet de retrouver un article APPROUVE ou REJETE apres decision.
        return produits.pourAdmin(
                        statut == null ? null : statut.name(),
                        boutiqueId,
                        ProduitServiceImpl.motifDeRecherche(q),
                        recent, taille, page * taille)
                .collectList()
                .flatMap(produitService::enrichirPourModeration)
                .flatMapMany(Flux::fromIterable);
    }

    @Override
    public Mono<ProduitResponse> deciderProduit(String moderateurId, UUID produitId,
                                                DecisionRequest decision) {
        exigerUnMotif(decision);
        if (decision.sens() == DecisionRequest.Sens.SUSPENDRE) {
            throw RefusExplique.demandeInvalide(
                    "Un article ne se suspend pas : il se rejette, ou son vendeur le retire "
                            + "de la vitrine.");
        }
        return produits.findById(produitId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(produit -> {
                    produit.setStatutModeration(
                            decision.sens() == DecisionRequest.Sens.APPROUVER
                                    ? StatutModeration.APPROUVE : StatutModeration.REJETE);
                    produit.setMotifDecision(decision.motif());
                    produit.setDecidePar(moderateurId);
                    produit.setDecideLe(LocalDateTime.now());
                    return produits.save(produit);
                })
                .doOnNext(sauve -> {
                    metriques.decisionDeModeration("produit", decision.sens().name());
                    log.info("Produit {} : {} par {}", sauve.getId(),
                            sauve.getStatutModeration(), moderateurId);
                })
                // Le destinataire est le PROPRIETAIRE de la boutique, retrouve
                // depuis l'article. L'article ne porte pas d'identifiant de
                // compte : la propriete passe par la boutique, et un second
                // chemin finirait par dire autre chose.
                .flatMap(sauve -> notifier(boutiques.findById(sauve.getBoutiqueId())
                        .flatMap(boutique -> notificateur.produit(
                                boutique.getAuthUserId(), sauve.getNom(),
                                sens(decision), decision.motif())))
                        .thenReturn(sauve))
                // JOURNAL D'AUDIT : qui a décidé quoi sur cet article.
                .flatMap(sauve -> audit.consignerModeration(moderateurId, "PRODUIT",
                        sauve.getId().toString(), detailsAudit(decision)).thenReturn(sauve))
                .map(produit -> MarketMapper.versReponse(produit, null, List.of(),
                        List.of(), List.of(), List.of()));
    }

    @Override
    public Flux<AvisResponse> avisAModerer(boolean recent, int page, int taille) {
        return avis.aModerer(recent, taille, page * taille).map(MarketMapper::versReponse);
    }

    @Override
    public Flux<AvisResponse> avisPourAdmin(StatutModeration statut, boolean recent, int page, int taille) {
        // Filtrable par statut (null = tous) : c'est ce qui permet de revoir un
        // avis APPROUVE ou REJETE apres decision, au lieu de le voir disparaitre.
        return avis.pourAdmin(statut == null ? null : statut.name(), recent, taille, page * taille)
                .map(MarketMapper::versReponse);
    }

    @Override
    public Mono<AvisResponse> corrigerAvis(UUID avisId, String commentaire) {
        // On corrige le TEXTE (fautes d'orthographe), pas la note ni le statut :
        // corriger n'est pas decider. Chaine vide = pas de commentaire.
        String propre = commentaire == null || commentaire.isBlank() ? null : commentaire.trim();
        return avis.findById(avisId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(unAvis -> {
                    unAvis.setCommentaire(propre);
                    return avis.save(unAvis);
                })
                .doOnNext(sauve -> log.info("Avis {} corrige (texte)", sauve.getId()))
                .map(MarketMapper::versReponse);
    }

    @Override
    public Mono<AvisResponse> deciderAvis(String moderateurId, UUID avisId,
                                          DecisionRequest decision) {
        exigerUnMotif(decision);
        if (decision.sens() == DecisionRequest.Sens.SUSPENDRE) {
            throw RefusExplique.demandeInvalide("Un avis se rejette, il ne se suspend pas.");
        }
        return avis.findById(avisId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(unAvis -> {
                    unAvis.setStatutModeration(
                            decision.sens() == DecisionRequest.Sens.APPROUVER
                                    ? StatutModeration.APPROUVE : StatutModeration.REJETE);
                    unAvis.setMotifDecision(decision.motif());
                    unAvis.setDecidePar(moderateurId);
                    unAvis.setDecideLe(LocalDateTime.now());
                    return avis.save(unAvis);
                })
                // La note moyenne du produit change : un avis approuve y entre,
                // un avis rejete en sort. Recalcule plutot qu'incremente — un
                // increment suppose connaitre l'etat precedent, et se
                // desynchronise des qu'une decision est reprise.
                .flatMap(sauve -> produits.reconcilierLesAgregats(sauve.getProduitId())
                        .thenReturn(sauve))
                .doOnNext(sauve -> {
                    metriques.decisionDeModeration("avis", decision.sens().name());
                    log.info("Avis {} : {} par {}", sauve.getId(),
                            sauve.getStatutModeration(), moderateurId);
                })
                // JOURNAL D'AUDIT : la DÉCISION est tracée (distinct du choix,
                // assumé, de ne pas notifier l'auteur de l'avis).
                // L'AUTEUR de l'avis est prévenu de la décision (courriel + in-app).
                .flatMap(sauve -> notifier(notificateur.avis(
                        sauve.getAuthUserId(), sens(decision), decision.motif()))
                        .thenReturn(sauve))
                .flatMap(sauve -> audit.consignerModeration(moderateurId, "AVIS",
                        sauve.getId().toString(), detailsAudit(decision)).thenReturn(sauve))
                .map(MarketMapper::versReponse);
    }

    /**
     * Rend un envoi de notification INCAPABLE de faire echouer son appelant.
     *
     * <p>Une decision de moderation est ecrite en base avant que cette methode
     * soit atteinte. Propager une erreur de notification annulerait donc la
     * REPONSE d'une operation deja faite : le moderateur verrait un echec,
     * reprendrait sa decision, et la file afficherait un element qui n'y est
     * plus.
     *
     * <p>L'echec est journalise par {@code NotificateurDeDecision}. Ce qui est
     * avale ici est ce qui lui echapperait.
     */
    private Mono<Void> notifier(Mono<Void> envoi) {
        return envoi.onErrorResume(erreur -> {
            log.warn("Notification de decision impossible ({}) : la decision reste "
                    + "acquise", erreur.getClass().getSimpleName());
            return Mono.empty();
        });
    }

    /**
     * Le sens d'une decision, pour le message envoye au vendeur.
     *
     * <p>Deux enumerations plutot qu'une : {@code DecisionRequest.Sens} decrit
     * ce qu'un moderateur DEMANDE — approuver, rejeter, suspendre — tandis que
     * {@code NotificateurDeDecision.Sens} porte ce qu'on ECRIT a quelqu'un.
     * Les confondre reviendrait a faire dependre le texte d'un courriel du
     * vocabulaire d'une API.
     */
    private static NotificateurDeDecision.Sens sens(DecisionRequest decision) {
        return switch (decision.sens()) {
            case APPROUVER -> NotificateurDeDecision.Sens.APPROUVE;
            case REJETER -> NotificateurDeDecision.Sens.REJETE;
            case SUSPENDRE -> NotificateurDeDecision.Sens.SUSPENDU;
        };
    }

    /** Un refus sans motif n'apprend rien a celui qui doit corriger. */
    private void exigerUnMotif(DecisionRequest decision) {
        if (decision.exigeUnMotif()
                && (decision.motif() == null || decision.motif().isBlank())) {
            throw RefusExplique.demandeInvalide(
                    "Un refus ou une suspension doit porter un motif : c'est lui qui "
                            + "permet de corriger.");
        }
    }
}
