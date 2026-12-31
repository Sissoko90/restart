package com.restart.market_service.service;

import com.restart.market_service.dto.request.AjustementStockRequest;
import com.restart.market_service.dto.request.CaracteristiqueRequest;
import com.restart.market_service.dto.request.CorrectionProduitRequest;
import com.restart.market_service.dto.request.CreationProduitRequest;
import com.restart.market_service.dto.request.PhotoRequest;
import com.restart.market_service.dto.request.PointCleRequest;
import com.restart.market_service.dto.request.VarianteRequest;
import com.restart.market_service.dto.response.MouvementStockResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.dto.response.ProduitCategorieResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.dto.response.StockLigneResponse;
import com.restart.market_service.security.PorteeDuCatalogue;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/** Le catalogue, et la gestion des articles par leur vendeur. */
public interface IProduitService {

    /**
     * Le catalogue, filtre par la portee du demandeur.
     *
     * <p>Les trois criteres sont independants et cumulables. {@code null}
     * neutralise un critere ; il n'elargit jamais la portee, qui vient de
     * {@code portee} seule.
     *
     * @param categorieId le rayon, ou {@code null} pour tous
     * @param vitrineId   la boutique dont on veut la vitrine, ou {@code null}.
     *                    Pose en INTERSECTION de la portee : demander la
     *                    vitrine d'une boutique non approuvee rend une page
     *                    vide, jamais ses articles
     * @param recherche   le terme, ou {@code null}/vide pour tout
     */
    Mono<PageResponse<ProduitResponse>> catalogue(PorteeDuCatalogue portee, UUID categorieId,
                                                  UUID vitrineId, String recherche,
                                                  int page, int taille);

    /** Une fiche, si la portee la permet. Sinon introuvable. */
    Mono<ProduitResponse> fiche(PorteeDuCatalogue portee, UUID produitId);

    /**
     * Les produits VISIBLES parmi une liste d'identifiants.
     *
     * <p>Sert a revalider une recommandation avant de la rendre : la reco vit
     * dans un autre service et ne detient pas la regle de visibilite. Elle soumet
     * ses candidats ; ce service ne rend que ceux que la {@code portee} permet de
     * voir, enrichis comme une page de catalogue (photos comprises, en un seul
     * appel media). Un identifiant hors portee est ABSENT du resultat, jamais une
     * erreur. L'ordre n'est pas significatif : l'appelant reordonne par son score.
     */
    Mono<List<ProduitResponse>> visiblesParIds(PorteeDuCatalogue portee, List<UUID> ids);

    /**
     * La PROJECTION {@code (produitId, categorieId)} des produits qui EXISTENT
     * parmi une liste d'identifiants.
     *
     * <p>Sert a analytics-service, hors chemin requete : valider qu'un
     * identifiant soumis par un client existe (contre les UUID forges pousses
     * dans un classement) et deriver la categorie d'un produit de sa fiche
     * plutot que de l'evenement. A la difference de {@link #visiblesParIds}, elle
     * ne resout AUCUNE portee et ne filtre PAS la visibilite : un produit present
     * ici EXISTE, il n'est pas pour autant « visible » (la reco revalide la
     * visibilite a la lecture). Elle n'expose que deux UUID — jamais nom, prix ou
     * photo. Un identifiant inconnu est simplement ABSENT du resultat.
     */
    Mono<List<ProduitCategorieResponse>> categoriesParIds(List<UUID> ids);

    /** La vitrine du vendeur : ses articles, quel que soit leur etat. */
    Mono<PageResponse<ProduitResponse>> mesProduits(String authUserId, int page, int taille);

    Mono<ProduitResponse> creer(String authUserId, CreationProduitRequest demande);

    /** Modifier RENVOIE l'article en moderation. */
    Mono<ProduitResponse> modifier(String authUserId, UUID produitId,
                                   CreationProduitRequest demande);

    /**
     * Correction par un MODERATEUR, avant validation : champs partiels + eventuels
     * remplacements de caracteristiques/points-cles. L'article doit etre EN_ATTENTE
     * et le RESTE (corriger n'est pas decider). Portee moderateur : pas de controle
     * de propriete.
     */
    Mono<ProduitResponse> corrigerProduit(UUID produitId, CorrectionProduitRequest demande);

    /**
     * Enrichit une liste de produits pour la MODERATION : photos signees,
     * variantes, caracteristiques et points-cles, en portee administrateur
     * (tout est visible). Reutilise l'unique moteur d'enrichissement pour que la
     * file de moderation montre exactement ce qui sera publie.
     */
    Mono<List<ProduitResponse>> enrichirPourModeration(List<com.restart.market_service.entities.Produit> produits);

    Mono<Void> remplacerLesPhotos(String authUserId, UUID produitId, List<PhotoRequest> photos);

    Mono<Void> remplacerLesVariantes(String authUserId, UUID produitId,
                                     List<VarianteRequest> variantes);

    Mono<Void> remplacerLesCaracteristiques(String authUserId, UUID produitId,
                                            List<CaracteristiqueRequest> caracteristiques);

    /** Remplace les points-cles ; comme tout contenu, RENVOIE l'article en moderation. */
    Mono<Void> remplacerLesPointsCles(String authUserId, UUID produitId,
                                      List<PointCleRequest> pointsCles);

    /** Retire ou remet l'article en vitrine, sans le supprimer. */
    Mono<Void> changerLActivation(String authUserId, UUID produitId, boolean actif);

    /**
     * Fixe le stock d'une declinaison (inventaire). NE RENVOIE PAS en moderation,
     * et journalise la variation. Rend la ligne d'historique creee.
     */
    Mono<MouvementStockResponse> ajusterStock(String authUserId, UUID produitId,
                                              UUID varianteId, AjustementStockRequest demande);

    /** Active ou desactive une declinaison, sans re-moderation. */
    Mono<Void> changerActivationVariante(String authUserId, UUID produitId,
                                         UUID varianteId, boolean actif);

    /**
     * Met tout l'article en promotion d'un pourcentage, ou la retire si
     * {@code pourcentage <= 0}. Applique a toutes les declinaisons : l'ancien
     * prix est conserve en reference (prix barre) et le prix courant baisse.
     *
     * <p>NE RENVOIE PAS en moderation : une promotion est une baisse de prix sur
     * un contenu deja approuve, pas un changement a relire. Rend la fiche a jour.
     */
    Mono<ProduitResponse> definirPromotion(String authUserId, UUID produitId, int pourcentage);

    /** L'historique de stock d'une declinaison, pagine. */
    Mono<PageResponse<MouvementStockResponse>> mouvements(String authUserId, UUID produitId,
                                                          UUID varianteId, int page, int taille);

    /** Le stock de toute la boutique, par declinaison, avec le drapeau « faible ». */
    Mono<List<StockLigneResponse>> stockDeLaBoutique(String authUserId);

    Mono<Void> supprimer(String authUserId, UUID produitId);
}
