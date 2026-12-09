package com.restart.market_service.service.impl;

import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.request.CaracteristiqueRequest;
import com.restart.market_service.dto.request.CreationProduitRequest;
import com.restart.market_service.dto.request.PhotoRequest;
import com.restart.market_service.dto.request.VarianteRequest;
import com.restart.market_service.dto.response.CaracteristiqueResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.dto.response.VarianteResponse;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.Produit;
import com.restart.market_service.entities.ProduitCaracteristique;
import com.restart.market_service.entities.ProduitPhoto;
import com.restart.market_service.entities.ProduitVariante;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.mapper.MarketMapper;
import com.restart.market_service.metrics.MarketMetrics;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.ProduitCaracteristiqueRepository;
import com.restart.market_service.repository.ProduitPhotoRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.repository.ProduitVarianteRepository;
import com.restart.market_service.security.PorteeDuCatalogue;
import com.restart.market_service.service.IProduitService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Le catalogue et la gestion des articles.
 *
 * <h2>LE N+1 EST LA QUESTION CENTRALE DE CETTE CLASSE</h2>
 *
 * Une page de catalogue affiche vingt articles, chacun avec ses photos. Ecrit
 * naivement, cela fait vingt lectures de photos et vingt appels a
 * media-service. {@link #enrichir} ramene donc les photos de toute la page en
 * UNE requete, et demande leurs liens signes en UN appel.
 *
 * <p>Les variantes et les caracteristiques ne sont PAS chargees pour une liste :
 * un ecran de catalogue n'en montre aucune. Elles n'apparaissent que sur la
 * fiche, ou le cout d'une lecture supplementaire est justifie.
 *
 * <h2>Toute ecriture repart EN_ATTENTE</h2>
 *
 * Creer, modifier, changer une photo ou un prix. Sans cette regle, il suffirait
 * de faire approuver un article anodin puis de le remplacer — et la moderation
 * ne servirait a rien.
 */
@Service
public class ProduitServiceImpl implements IProduitService {

    private static final Logger log = LoggerFactory.getLogger(ProduitServiceImpl.class);

    /** Sans devise explicite, celle du marche. Jamais nulle : la base la refuse. */
    private static final String DEVISE_PAR_DEFAUT = "XOF";

    private final ProduitRepository produits;
    private final ProduitPhotoRepository photos;
    private final ProduitVarianteRepository variantes;
    private final ProduitCaracteristiqueRepository caracteristiques;
    private final BoutiqueRepository boutiques;
    private final ClientMedia media;
    private final MarketMetrics metriques;

    public ProduitServiceImpl(ProduitRepository produits, ProduitPhotoRepository photos,
                              ProduitVarianteRepository variantes,
                              ProduitCaracteristiqueRepository caracteristiques,
                              BoutiqueRepository boutiques, ClientMedia media,
                              MarketMetrics metriques) {
        this.produits = produits;
        this.photos = photos;
        this.variantes = variantes;
        this.caracteristiques = caracteristiques;
        this.boutiques = boutiques;
        this.media = media;
        this.metriques = metriques;
    }

    // ================================================================
    // LECTURES
    // ================================================================

    @Override
    public Mono<PageResponse<ProduitResponse>> catalogue(PorteeDuCatalogue portee,
                                                         UUID categorieId, UUID vitrineId,
                                                         String recherche,
                                                         int page, int taille) {
        int decalage = page * taille;
        String motif = motifDeRecherche(recherche);

        // UNE requete, TROIS criteres, et un COUNT qui porte les memes.
        //
        // Il y avait deux branches ici — catalogue et recherche — et leurs
        // criteres avaient diverge : la branche recherche ne passait pas
        // categorieId. Choisir un rayon puis taper un mot rendait tout le
        // catalogue, le rayon reste affiche a l'ecran comme s'il filtrait.
        //
        // Le meme defaut avait deja frappe le COUNT, qui ignorait le terme et
        // annoncait quarante-neuf pages vides. Deux occurrences du meme motif
        // dans la meme methode : le probleme n'etait pas l'oubli, c'etait la
        // duplication. Les criteres se neutralisent maintenant par IS NULL,
        // et il n'y a plus de combinaison a oublier.
        Flux<Produit> trouves = produits.catalogue(portee.administrateur(), portee.boutiqueId(),
                portee.professionnel(), portee.pays(), categorieId, vitrineId, motif,
                taille, decalage);
        Mono<Long> total = produits.compterLeCatalogue(portee.administrateur(),
                portee.boutiqueId(), portee.professionnel(), portee.pays(), categorieId,
                vitrineId, motif);

        // La duree est mesuree BOUT EN BOUT : lecture, enrichissement et appel
        // a media-service compris. Chronometrer la seule requete SQL
        // masquerait precisement ce qui se degrade en premier — un N+1
        // reintroduit dans l'enrichissement.
        long debut = System.nanoTime();
        return trouves.collectList()
                .flatMap(liste -> enrichir(liste, false, portee))
                .zipWith(total)
                .map(paire -> PageResponse.de(paire.getT1(), paire.getT2(), page, taille))
                .doFinally(fin -> metriques.dureeDuCatalogue().record(
                        System.nanoTime() - debut, java.util.concurrent.TimeUnit.NANOSECONDS));
    }

    @Override
    public Mono<ProduitResponse> fiche(PorteeDuCatalogue portee, UUID produitId) {
        return produits.parIdentifiantVisible(produitId, portee.administrateur(),
                        portee.boutiqueId(), portee.professionnel(), portee.pays())
                // Hors portee ou inexistant : la MEME reponse. Un 403
                // confirmerait que la reference existe.
                //
                // La metrique est posee ICI, sur le seul chemin ou un refus de
                // portee se produit. Aucune etiquette ne porte l'identifiant
                // demande : une metrique est conservee longtemps et exportee
                // largement, et y inscrire ce que quelqu'un a tente de voir en
                // ferait un journal d'activite personnel.
                .switchIfEmpty(Mono.defer(() -> {
                    metriques.horsPortee();
                    return Mono.error(MarketException.introuvable());
                }))
                // La portee est passee a l'enrichissement : elle decide si le
                // prix de gros est montre (un particulier ne doit pas le lire).
                .flatMap(produit -> enrichir(List.of(produit), true, portee))
                .map(liste -> liste.get(0));
    }

    @Override
    public Mono<PageResponse<ProduitResponse>> mesProduits(String authUserId, int page,
                                                           int taille) {
        return maBoutique(authUserId)
                .flatMap(boutique -> produits
                        .parBoutique(boutique.getId(), taille, page * taille)
                        .collectList()
                        // `true` : LES DECLINAISONS SONT INCLUSES.
                        //
                        // C'etait `false`, comme pour le catalogue public — et
                        // c'est juste la-bas : une page de vingt cartes n'en
                        // montre aucune. Mais sur SA PROPRE vitrine, le
                        // vendeur vient precisement verifier son stock par
                        // declinaison.
                        //
                        // Mesure du 2026-11-16 : la liste rendait
                        // `variantes: []` sur trois articles qui en ont, et
                        // l'ecran vendeur affichait « aucune declinaison :
                        // l'article n'est pas commandable » — une affirmation
                        // fausse, qui envoie ajouter ce qui existe deja.
                        //
                        // Le cout est un N+1 borne par la taille de la page,
                        // sur un chemin qu'un seul vendeur appelle pour sa
                        // seule boutique. Rien a voir avec le catalogue, que
                        // tout visiteur traverse.
                        .flatMap(liste -> enrichir(liste, true))
                        .flatMap(liste -> produits.compterParBoutique(boutique.getId())
                                // LE VRAI TOTAL, et non `liste.size()`.
                                //
                                // Le total valait la taille de la page : un
                                // vendeur de cent cinquante articles en voyait
                                // cent, et l'ecran annoncait cent. Il CACHAIT
                                // ce qui existe, et le vendeur ne cherche pas
                                // ce qu'il croit absent.
                                .map(total -> PageResponse.de(liste, total, page, taille))));
    }

    // ================================================================
    // ECRITURES
    // ================================================================

    @Override
    public Mono<ProduitResponse> creer(String authUserId, CreationProduitRequest demande) {
        if (aucunCanal(demande)) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Un article doit etre vendu au moins a un canal : particuliers ou professionnels."));
        }
        return maBoutiqueApprouvee(authUserId)
                .flatMap(boutique -> {
                    Produit produit = new Produit();
                    produit.setBoutiqueId(boutique.getId());
                    // Le pays vient de la BOUTIQUE, denormalise pour que
                    // l'index du catalogue le couvre.
                    produit.setPays(boutique.getPays());
                    appliquer(produit, demande);
                    produit.setStatutModeration(StatutModeration.EN_ATTENTE);
                    produit.setActif(Boolean.TRUE);
                    return produits.save(produit);
                })
                .doOnNext(cree -> log.info("Produit {} cree, en attente de moderation",
                        cree.getId()))
                .flatMap(produit -> enrichir(List.of(produit), true))
                .map(liste -> liste.get(0));
    }

    @Override
    public Mono<ProduitResponse> modifier(String authUserId, UUID produitId,
                                          CreationProduitRequest demande) {
        if (aucunCanal(demande)) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Un article doit etre vendu au moins a un canal : particuliers ou professionnels."));
        }
        return mien(authUserId, produitId)
                .flatMap(produit -> {
                    appliquer(produit, demande);
                    return renvoyerEnModeration(produit);
                })
                .flatMap(produit -> enrichir(List.of(produit), true))
                .map(liste -> liste.get(0));
    }

    @Override
    public Mono<Void> remplacerLesPhotos(String authUserId, UUID produitId,
                                         List<PhotoRequest> demandees) {
        if (demandees != null && demandees.stream().filter(PhotoRequest::principale).count() > 1) {
            return Mono.error(RefusExplique.demandeInvalide(
                    "Une seule photo peut etre principale."));
        }
        return mien(authUserId, produitId)
                // Remplacement COMPLET et non ajout : l'ecran d'edition rend
                // l'etat voulu de la galerie, ordre compris. Une API d'ajout
                // obligerait le client a calculer un diff, et deux clients le
                // calculeraient differemment.
                .flatMap(produit -> photos.deleteByProduitId(produitId)
                        .thenMany(Flux.fromIterable(demandees == null ? List.<PhotoRequest>of()
                                : demandees))
                        .index()
                        .map(paire -> {
                            ProduitPhoto photo = new ProduitPhoto();
                            photo.setProduitId(produitId);
                            photo.setDocumentId(paire.getT2().documentId());
                            photo.setPosition(paire.getT2().position() != null
                                    ? paire.getT2().position() : paire.getT1().intValue());
                            photo.setPrincipale(paire.getT2().principale());
                            return photo;
                        })
                        .collectList()
                        .flatMapMany(photos::saveAll)
                        .then(renvoyerEnModeration(produit)))
                .then();
    }

    @Override
    public Mono<Void> remplacerLesVariantes(String authUserId, UUID produitId,
                                            List<VarianteRequest> demandees) {
        return mien(authUserId, produitId)
                .flatMap(produit -> variantes.deleteByProduitId(produitId)
                        .thenMany(Flux.fromIterable(demandees == null
                                ? List.<VarianteRequest>of() : demandees))
                        .map(demande -> {
                            ProduitVariante variante = new ProduitVariante();
                            variante.setProduitId(produitId);
                            variante.setSku(demande.sku());
                            variante.setCouleur(demande.couleur());
                            variante.setTaille(demande.taille());
                            variante.setPrix(demande.prix());
                            variante.setPrixGros(demande.prixGros());
                            // Defaut 1 quand le client ne precise rien : le prix
                            // de gros s'applique alors des la premiere unite.
                            variante.setQuantiteMiniGros(
                                    demande.quantiteMiniGros() == null ? 1 : demande.quantiteMiniGros());
                            variante.setStock(demande.stock());
                            variante.setActif(Boolean.TRUE);
                            return variante;
                        })
                        .collectList()
                        .flatMap(liste -> {
                            // Pros ⇒ une offre de gros reelle : au moins une
                            // variante doit porter un prix de gros, sinon cocher
                            // « professionnels » ne veut rien dire.
                            if (Boolean.TRUE.equals(produit.getAccessiblePro())
                                    && !liste.isEmpty()
                                    && liste.stream().noneMatch(v -> v.getPrixGros() != null)) {
                                return Mono.<Void>error(RefusExplique.demandeInvalide(
                                        "Cet article est propose aux professionnels : definissez "
                                        + "un prix de gros sur au moins une variante."));
                            }
                            return variantes.saveAll(liste).then();
                        })
                        .then(renvoyerEnModeration(produit)))
                .then();
    }

    @Override
    public Mono<Void> remplacerLesCaracteristiques(String authUserId, UUID produitId,
                                                   List<CaracteristiqueRequest> demandees) {
        return mien(authUserId, produitId)
                .flatMap(produit -> caracteristiques.deleteByProduitId(produitId)
                        .thenMany(Flux.fromIterable(demandees == null
                                ? List.<CaracteristiqueRequest>of() : demandees))
                        .index()
                        .map(paire -> {
                            ProduitCaracteristique c = new ProduitCaracteristique();
                            c.setProduitId(produitId);
                            c.setCle(paire.getT2().cle());
                            c.setValeur(paire.getT2().valeur());
                            c.setPosition(paire.getT1().intValue());
                            return c;
                        })
                        .collectList()
                        .flatMapMany(caracteristiques::saveAll)
                        .then(renvoyerEnModeration(produit)))
                .then();
    }

    @Override
    public Mono<Void> changerLActivation(String authUserId, UUID produitId, boolean actif) {
        return mien(authUserId, produitId)
                .flatMap(produit -> {
                    // Retirer de la vitrine ne RENVOIE PAS en moderation : le
                    // contenu n'a pas change. C'est la seule ecriture dans ce
                    // cas, et c'est pour cela qu'elle a son propre endpoint.
                    produit.setActif(actif);
                    return produits.save(produit);
                })
                .then();
    }

    @Override
    public Mono<Void> supprimer(String authUserId, UUID produitId) {
        // Photos, variantes et caracteristiques partent par ON DELETE CASCADE,
        // declare en base. Les supprimer ici en plus ferait deux endroits ou la
        // regle vit, et l'un des deux finirait par oublier une table.
        return mien(authUserId, produitId).flatMap(produits::delete);
    }

    // ================================================================
    // AIDES
    // ================================================================

    /**
     * Le motif {@code LIKE} d'une recherche, jokers ECHAPPES.
     *
     * <h3>Le defaut que cette methode ferme</h3>
     *
     * Le motif etait {@code "%" + terme + "%"}, sans echappement. Un terme
     * valant {@code %} donnait donc {@code %%%} — trois jokers — qui
     * correspond a TOUT. Et un terme valant {@code _} correspondait a
     * n'importe quel caractere.
     *
     * <p>Ce n'est pas une faille : la clause de visibilite s'applique quand
     * meme, et la taille de page est plafonnee. C'est un defaut de
     * COMPORTEMENT, et il se voit des qu'un article s'appelle « Solde -50% » ou
     * « T_shirt » : le chercher par son nom exact ne le trouve pas, tandis
     * qu'une frappe de travers ramene le catalogue.
     *
     * <h3>L'ANTISLASH D'ABORD</h3>
     *
     * Son remplacement doit preceder les deux autres, faute de quoi les
     * antislashs qu'ils introduisent seraient echappes a leur tour : le terme
     * {@code %} deviendrait {@code \\%}, c'est-a-dire un antislash litteral
     * suivi d'un joker — l'inverse du but.
     *
     * @return le motif, ou {@code null} si la recherche est vide
     */
    static String motifDeRecherche(String recherche) {
        if (recherche == null || recherche.isBlank()) {
            return null;
        }
        String terme = recherche.trim()
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + terme + "%";
    }

    private Mono<Produit> renvoyerEnModeration(Produit produit) {
        produit.setStatutModeration(StatutModeration.EN_ATTENTE);
        produit.setMotifDecision(null);
        produit.setDecidePar(null);
        produit.setDecideLe(null);
        return produits.save(produit);
    }

    private void appliquer(Produit produit, CreationProduitRequest demande) {
        produit.setNom(demande.nom());
        produit.setDescription(demande.description());
        produit.setPrix(demande.prix());
        produit.setDevise(demande.devise() == null || demande.devise().isBlank()
                ? DEVISE_PAR_DEFAUT : demande.devise().toUpperCase());
        produit.setCategorieId(demande.categorieId());
        produit.setAccessibleParticulier(demande.accessibleParticulier());
        produit.setAccessiblePro(demande.accessiblePro());
    }

    /**
     * Un article doit etre vendu a AU MOINS un canal. Les deux faux, c'est un
     * article que personne ne verrait — un refus explique, pas un article muet.
     */
    private static boolean aucunCanal(CreationProduitRequest demande) {
        return !Boolean.TRUE.equals(demande.accessibleParticulier())
                && !Boolean.TRUE.equals(demande.accessiblePro());
    }

    /** La boutique du compte, ou introuvable. */
    private Mono<Boutique> maBoutique(String authUserId) {
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()));
    }

    /**
     * La boutique du compte, APPROUVEE.
     *
     * <p>Une boutique en attente ne peut pas creer d'article : elle produirait
     * un stock d'articles a moderer avant meme que son dossier ne soit examine.
     * Le refus est explique, parce que l'auteur peut agir dessus.
     */
    private Mono<Boutique> maBoutiqueApprouvee(String authUserId) {
        return maBoutique(authUserId)
                .flatMap(boutique -> boutique.getStatut() == StatutBoutique.APPROUVEE
                        ? Mono.just(boutique)
                        : Mono.error(RefusExplique.etatIncompatible(
                                "Votre boutique n'est pas encore approuvee. Vous pourrez "
                                        + "publier des articles des que la moderation aura "
                                        + "valide votre dossier.")));
    }

    /** Un article de MA boutique, ou introuvable. */
    private Mono<Produit> mien(String authUserId, UUID produitId) {
        return maBoutique(authUserId)
                .flatMap(boutique -> produits.findById(produitId)
                        .filter(produit -> boutique.getId().equals(produit.getBoutiqueId()))
                        // L'article d'autrui est INTROUVABLE, pas interdit :
                        // distinguer les deux dirait quels identifiants
                        // existent.
                        .switchIfEmpty(Mono.error(MarketException.introuvable())));
    }

    /**
     * Ajoute photos — et, pour une fiche, variantes et caracteristiques.
     *
     * <h3>UNE requete de photos et UN appel a media-service pour TOUTE la page</h3>
     *
     * C'est la raison d'etre de cette methode. Ecrit par produit, ce serait
     * vingt lectures et vingt appels sortants pour un ecran de catalogue.
     *
     * <h3>Une photo non signable est OMISE, jamais rendue brute</h3>
     *
     * media-service ne signe que les types autorises. Rendre l'identifiant a
     * defaut donnerait au client un lien qu'il ne peut pas suivre.
     */
    private Mono<List<ProduitResponse>> enrichir(List<Produit> liste, boolean fiche) {
        // Contextes PROPRIETAIRE/ADMIN (mes articles, creation, modification,
        // moderation) : portee nulle = visibilite PLEINE, le prix de gros est
        // montre. Les lectures publiques (catalogue, fiche) passent leur portee.
        return enrichir(liste, fiche, null);
    }

    private Mono<List<ProduitResponse>> enrichir(List<Produit> liste, boolean fiche,
                                                 PorteeDuCatalogue portee) {
        if (liste.isEmpty()) {
            return Mono.just(List.of());
        }
        List<UUID> identifiants = liste.stream().map(Produit::getId).toList();

        Mono<Map<UUID, List<ProduitPhoto>>> parProduit = Flux.fromIterable(identifiants)
                .flatMap(photos::findByProduitIdOrderByPositionAsc)
                .collectMultimap(ProduitPhoto::getProduitId)
                .map(carte -> carte.entrySet().stream().collect(
                        java.util.stream.Collectors.toMap(Map.Entry::getKey,
                                e -> List.copyOf(e.getValue()))));

        return parProduit.flatMap(photosParProduit -> {
            List<String> documents = photosParProduit.values().stream()
                    .flatMap(List::stream)
                    .sorted(Comparator.comparing(ProduitPhoto::getPosition,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .map(ProduitPhoto::getDocumentId)
                    .distinct()
                    .toList();

            return media.liensSignes(documents).flatMap(liens -> {
                // Une photo non signee est OMISE de la reponse : la fiche
                // s'affiche sans elle. Degradation voulue, mais SILENCIEUSE —
                // aucune erreur HTTP ne le signale. Sans ce compteur, un
                // catalogue entier peut perdre ses images sans que rien ne
                // l'indique.
                metriques.photosNonSignees(documents.size() - liens.size());
                return Flux.fromIterable(liste)
                        .concatMap(produit -> composer(produit,
                                photosParProduit.getOrDefault(produit.getId(), List.of()),
                                liens, fiche, portee))
                        .collectList();
            });
        });
    }

    private Mono<ProduitResponse> composer(Produit produit, List<ProduitPhoto> sesPhotos,
                                           Map<String, String> liens, boolean fiche,
                                           PorteeDuCatalogue portee) {
        List<String> urls = new ArrayList<>();
        sesPhotos.stream()
                .sorted(Comparator.comparing(ProduitPhoto::getPrincipale,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(ProduitPhoto::getPosition,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                .forEach(photo -> {
                    String url = liens.get(photo.getDocumentId());
                    if (url != null) {
                        urls.add(url);
                    }
                });

        Mono<String> nomBoutique = boutiques.findById(produit.getBoutiqueId())
                .map(Boutique::getNom).defaultIfEmpty("");

        if (!fiche) {
            return nomBoutique.map(nom -> MarketMapper.versReponse(produit, nom, urls,
                    List.of(), List.of()));
        }

        // Le prix de gros n'est montre qu'a qui y a droit : un pro sur un article
        // ouvert au gros, un admin, ou le proprietaire. Un particulier ne lit que
        // le prix de detail. portee nulle = contexte proprietaire/admin = plein.
        boolean voitGros = portee == null
                || portee.administrateur()
                || (portee.boutiqueId() != null
                        && portee.boutiqueId().equals(produit.getBoutiqueId()))
                || (portee.professionnel() && Boolean.TRUE.equals(produit.getAccessiblePro()));
        Mono<List<VarianteResponse>> sesVariantes = variantes.findByProduitId(produit.getId())
                .map(v -> MarketMapper.versReponse(v, voitGros)).collectList();
        Mono<List<CaracteristiqueResponse>> sesCaracteristiques =
                caracteristiques.findByProduitIdOrderByPositionAsc(produit.getId())
                        .map(MarketMapper::versReponse).collectList();

        return Mono.zip(nomBoutique, sesVariantes, sesCaracteristiques)
                .map(t -> MarketMapper.versReponse(produit, t.getT1(), urls,
                        t.getT2(), t.getT3()));
    }
}
