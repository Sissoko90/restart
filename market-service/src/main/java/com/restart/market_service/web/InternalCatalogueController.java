package com.restart.market_service.web;

import com.restart.market_service.dto.request.ProjectionCategoriesRequest;
import com.restart.market_service.dto.request.VisibiliteProduitsRequest;
import com.restart.market_service.dto.response.ProduitCategorieResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.security.ResolveurDePortee;
import com.restart.market_service.service.IProduitService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Le catalogue en LECTURE, pour un autre service.
 *
 * <h2>Pourquoi cette surface existe, a cote de {@code InternalStockController}</h2>
 *
 * analytics-service calcule des classements de popularite, puis doit REVALIDER
 * ses candidats avant de les rendre : un produit supprime, en attente de
 * moderation, ou d'une boutique suspendue ne doit jamais apparaitre dans un
 * rail. La regle de visibilite vit ICI — {@code PorteeDuCatalogue}, detenteur
 * unique — et c'est market qui conclut, jamais l'appelant.
 *
 * <p>C'est exactement le principe de {@code ReservationStockRequest} : l'appelant
 * ne transmet qu'un identifiant de compte (ou rien), et ce service resout la
 * portee. Lui laisser annoncer pays/boutique/profession permettrait de voir ce
 * qui ne lui est pas destine.
 *
 * <h2>Trois controles, aucun suffisant seul</h2>
 *
 * Aucune route de passerelle ne mene sous {@code /internal} : c'est ce qui le
 * rend injoignable de l'exterieur. La chaine de securite de ce module y ajoute
 * {@code AutorisationInterne} (secret partage) et {@code GatewayAccessWebFilter}
 * (reseau prive). Le routage, le reseau, le secret.
 *
 * <h2>Ceci n'est PAS un contournement de la portee</h2>
 *
 * La reponse est celle que l'acheteur lui-meme obtiendrait du catalogue : meme
 * clause de visibilite, meme enrichissement « liste ». Un administrateur n'y voit
 * pas plus (pas de derogation : un rail est un etalage, pas un ecran de
 * moderation).
 */
@RestController
@RequestMapping("/internal/market/produits")
public class InternalCatalogueController {

    private final ResolveurDePortee portees;
    private final IProduitService produits;

    public InternalCatalogueController(ResolveurDePortee portees, IProduitService produits) {
        this.portees = portees;
        this.produits = produits;
    }

    /**
     * Parmi les identifiants soumis, ceux que la portee du demandeur permet de
     * voir — enrichis comme une page de catalogue.
     *
     * <p>Un POST et non un GET, pour la meme raison que {@code /decrire} : la
     * demande porte une liste d'identifiants et la portee de l'appelant, qui ne
     * tiennent pas proprement dans une URL et ne doivent pas etre journalises
     * dans les acces.
     *
     * <p>Les candidats hors portee sont ABSENTS du resultat ; l'ordre de sortie
     * n'est pas significatif (l'appelant reordonne par son score de popularite).
     */
    @PostMapping("/visibles")
    public Mono<List<ProduitResponse>> visibles(@Valid @RequestBody VisibiliteProduitsRequest demande) {
        return portees.pourLeCompteOuAnonyme(demande.authUserId())
                .flatMap(portee -> produits.visiblesParIds(portee, demande.produitIds()));
    }

    /**
     * La projection {@code (produitId, categorieId)} des produits qui EXISTENT
     * parmi les identifiants soumis.
     *
     * <p>Distincte de {@code /visibles} : elle ne resout aucune portee et ne
     * filtre pas la visibilite. analytics-service s'en sert, hors chemin requete,
     * pour deux choses — ecarter les identifiants FORGES (un UUID inconnu est
     * absent du resultat) et deriver la categorie d'un produit de sa fiche plutot
     * que de l'evenement, non fiable. La reponse n'expose que deux UUID : aucun
     * nom, prix, photo ni etat de moderation ne fuite. La visibilite reste
     * revalidee a la lecture, par {@code /visibles}.
     *
     * <p>Un POST pour la meme raison que {@code /visibles} : une liste
     * d'identifiants ne tient pas proprement dans une URL et ne doit pas finir
     * dans les journaux d'acces.
     */
    @PostMapping("/categories")
    public Mono<List<ProduitCategorieResponse>> categories(
            @Valid @RequestBody ProjectionCategoriesRequest demande) {
        return produits.categoriesParIds(demande.produitIds());
    }
}
