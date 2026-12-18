package com.restart.market_service.web;

import com.restart.market_service.constants.CheminsDuMarche;
import com.restart.market_service.dto.request.AvisRequest;
import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.security.ResolveurDePortee;
import com.restart.market_service.service.IAvisService;
import com.restart.market_service.service.IProduitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Le catalogue, tel que le demandeur a le droit de le voir.
 *
 * <h2>Aucun parametre ne decide de la portee</h2>
 *
 * Ni le pays, ni la qualite de professionnel ne figurent dans la signature de
 * ces methodes : {@link ResolveurDePortee} les etablit a partir du jeton, de la
 * base et de user-service. Les accepter en parametre serait offrir a chacun le
 * moyen d'elargir ce qu'il voit.
 *
 * <h2>Pourquoi ce catalogue n'est PAS public</h2>
 *
 * Une vitrine ordinaire se lit sans compte. Ici, ce qu'on montre depend de qui
 * regarde — son pays, sa qualite — donc il faut le savoir pour repondre. Un
 * acces anonyme devrait montrer soit tout, soit rien.
 */
@RestController
@RequestMapping(CheminsDuMarche.PRODUITS)
@Tag(name = "Catalogue", description = "Les articles visibles par le demandeur")
public class CatalogueController {

    private final IProduitService produits;
    private final IAvisService avis;
    private final ResolveurDePortee portees;
    private final Pagination pagination;
    private final com.restart.market_service.repository.RechercheTermeRepository recherches;

    public CatalogueController(IProduitService produits, IAvisService avis,
                               ResolveurDePortee portees, Pagination pagination,
                               com.restart.market_service.repository.RechercheTermeRepository recherches) {
        this.produits = produits;
        this.avis = avis;
        this.portees = portees;
        this.pagination = pagination;
        this.recherches = recherches;
    }

    /**
     * Enregistre un terme recherché (best-effort, détaché). Normalisé en
     * minuscules, espaces repliés, 2 à 40 caractères ; en dehors, on ignore.
     * Alimente « les mots les plus recherchés » (RechercheController).
     *
     * <h3>Pourquoi normaliser ET borner</h3>
     *
     * Ce chemin est PUBLIC et l'index n'est pas modéré : sans garde-fou, chaque
     * appelant anonyme peut y écrire ce qu'il veut. La normalisation (trim,
     * minuscules, espaces repliés) évite que « Bazin », « bazin » et
     * « bazin  » comptent pour trois termes distincts, et la borne haute (40)
     * empêche d'enfler l'index — et donc l'accueil — avec des chaînes forgées.
     */
    private void compterLaRecherche(String q) {
        if (q == null) {
            return;
        }
        String terme = q.trim().toLowerCase().replaceAll("\\s+", " ");
        if (terme.length() < 2 || terme.length() > 40) {
            return;
        }
        recherches.incrementer(terme, java.time.LocalDateTime.now())
                .onErrorResume(e -> reactor.core.publisher.Mono.empty())
                .subscribe();
    }

    /**
     * Le catalogue, avec trois filtres cumulables.
     *
     * <h3>{@code boutique} ne donne acces a rien de plus</h3>
     *
     * Ce parametre vient d'un inconnu : il RESTREINT la page a une boutique,
     * il ne contourne pas la portee. Demander la vitrine d'une boutique en
     * attente, rejetee ou suspendue rend une page vide — le meme resultat que
     * pour une boutique qui n'existe pas, et c'est voulu : distinguer les deux
     * dirait a qui enumere des identifiants lesquels correspondent a un
     * commercant reel.
     *
     * <p>C'est pourquoi il n'existe pas de chemin
     * {@code /boutiques/{id}/produits} : un second chemin serait un second
     * detenteur de la regle de visibilite, et ce depot a deja paye cinq fois
     * cette erreur.
     */
    @GetMapping
    @Operation(summary = "Lister le catalogue",
            description = "Un particulier ne voit que les articles publics de SON pays ; "
                    + "un compte professionnel voit tous les pays et les prix de gros. "
                    + "Les filtres categorie, boutique et q sont cumulables.")
    public Mono<PageResponse<ProduitResponse>> lister(
            @RequestParam(required = false) UUID categorie,
            @RequestParam(required = false) UUID boutique,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        int p = pagination.page(page);
        int t = pagination.taille(taille);
        // VITRINE : portee publique (approuves seulement), meme pour un admin.
        return portees.couranteVitrine()
                .flatMap(portee -> produits.catalogue(portee, categorie, boutique, q, p, t))
                // On n'indexe le terme (best-effort) QUE s'il a donne des resultats
                // dans la portee de l'appelant. Compter une recherche infructueuse
                // laisserait un anonyme pousser des mots-cles bidon vers l'accueil
                // (« les plus recherches ») sans qu'aucun article ne leur corresponde.
                .doOnNext(resultat -> {
                    if (resultat.total() > 0) {
                        compterLaRecherche(q);
                    }
                });
    }

    @GetMapping("/{produitId}")
    @Operation(summary = "La fiche d'un article",
            description = "Rend 404 si l'article est hors de la portee du demandeur : "
                    + "un 403 confirmerait que la reference existe.")
    public Mono<ProduitResponse> fiche(@PathVariable UUID produitId) {
        return portees.couranteVitrine().flatMap(portee -> produits.fiche(portee, produitId));
    }

    @GetMapping("/{produitId}/avis")
    @Operation(summary = "Les avis publies d'un article")
    public Flux<AvisResponse> avis(@PathVariable UUID produitId,
                                   @RequestParam(required = false) Integer page,
                                   @RequestParam(required = false) Integer taille) {
        int p = pagination.page(page);
        int t = pagination.taille(taille);
        return portees.courante()
                .flatMapMany(portee -> avis.publies(portee, produitId, p, t));
    }

    @PostMapping("/{produitId}/avis")
    @Operation(summary = "Deposer ou remplacer son avis",
            description = "Un seul avis par personne et par article. Un second envoi "
                    + "remplace le premier, et repart en moderation.")
    public Mono<AvisResponse> noter(@PathVariable UUID produitId,
                                    @Valid @RequestBody AvisRequest demande) {
        return portees.courante()
                .flatMap(portee -> avis.deposer(portee, produitId, demande));
    }

    @GetMapping("/{produitId}/avis/moi")
    @Operation(summary = "Son propre avis, meme en attente ou rejete",
            description = "Un avis qui disparait apres envoi se reecrit, et la contrainte "
                    + "d'unicite le refuse alors sans expliquer pourquoi.")
    public Mono<ResponseEntity<AvisResponse>> monAvis(@PathVariable UUID produitId) {
        // 200 avec l'avis, ou 204 si la personne n'en a pas encore : pas de 404.
        // Un premier affichage de fiche n'est pas une erreur a journaliser.
        return portees.courante()
                .flatMap(portee -> avis.mien(portee.authUserId(), produitId))
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.noContent().build());
    }
}
