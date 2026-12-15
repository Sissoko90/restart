package com.restart.market_service.web;

import com.restart.market_service.dto.request.CorrectionAvisRequest;
import com.restart.market_service.dto.request.CorrectionProduitRequest;
import com.restart.market_service.dto.request.CreationMarqueRequest;
import com.restart.market_service.dto.request.DecisionRequest;
import com.restart.market_service.dto.request.GalerieMarqueRequest;
import com.restart.market_service.dto.request.MajMarqueRequest;
import com.restart.market_service.dto.response.AvisResponse;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.CategorieResponse;
import com.restart.market_service.dto.response.DocumentBoutiqueResponse;
import com.restart.market_service.dto.response.MarqueResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.enums.StatutModeration;
import com.restart.market_service.service.ICategorieService;
import com.restart.market_service.service.IMarqueService;
import com.restart.market_service.service.IModerationService;
import com.restart.market_service.service.IProduitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * La moderation, et l'arbre du catalogue en ecriture.
 *
 * <h2>Deux couches, et c'est volontaire</h2>
 *
 * {@code /admin/**} exige deja {@code ROLE_ADMIN} dans la chaine de securite.
 * Les {@code @PreAuthorize} ci-dessous ne la remplacent pas : ils la doublent.
 *
 * <p>Ce depot a deja trouve trente-trois {@code @PreAuthorize} rendues inertes
 * par l'absence de l'annotation qui les active. Reposer sur une seule couche,
 * c'est reposer sur celle qui a deja disparu une fois.
 *
 * <h2>Le moderateur est identifie, et son identite est ECRITE</h2>
 *
 * {@code decidePar} garde le sujet du jeton. Une decision anonyme ne peut ni
 * se discuter, ni s'expliquer a celui qui l'a subie.
 */
@RestController
@RequestMapping("/admin/market")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Moderation", description = "Validation des boutiques, articles et avis")
public class AdminMarketController {

    private final IModerationService moderation;
    private final IProduitService produits;
    private final ICategorieService categories;
    private final IMarqueService marques;
    private final Pagination pagination;

    public AdminMarketController(IModerationService moderation, IProduitService produits,
                                 ICategorieService categories, IMarqueService marques,
                                 Pagination pagination) {
        this.moderation = moderation;
        this.produits = produits;
        this.categories = categories;
        this.marques = marques;
        this.pagination = pagination;
    }

    // -------------------------------------------------------------- boutiques

    @GetMapping("/boutiques")
    @Operation(summary = "Les boutiques, filtrables par statut et recherche",
            description = "Sans filtre : tous statuts, les plus recentes d'abord. "
                    + "`statut` restreint a un etat ; `q` cherche sur nom, RCCM, NIF, ville ; "
                    + "`tri=ancien` inverse l'ordre (plus anciennes d'abord), `recent` par defaut.")
    public Flux<BoutiqueResponse> boutiques(@RequestParam(required = false) StatutBoutique statut,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(required = false, defaultValue = "recent") String tri,
                                            @RequestParam(required = false) Integer page,
                                            @RequestParam(required = false) Integer taille) {
        // `recent` par defaut : seul `tri=ancien` demande l'ordre inverse. Une
        // valeur inconnue retombe donc sur « plus recentes », l'ordre attendu.
        boolean recent = !"ancien".equalsIgnoreCase(tri);
        return moderation.boutiquesPourAdmin(statut, q, recent,
                pagination.page(page), pagination.taille(taille));
    }

    @GetMapping("/boutiques/{boutiqueId}/documents")
    @Operation(summary = "Les pieces justificatives d'une boutique, avec lien signe",
            description = "Pour l'examen du dossier : chaque piece porte un lien de "
                    + "previsualisation signe par media-service (nul si non signable).")
    public Flux<DocumentBoutiqueResponse> documentsBoutique(@PathVariable UUID boutiqueId) {
        return moderation.documentsDeLaBoutique(boutiqueId);
    }

    @PostMapping("/boutiques/{boutiqueId}/decision")
    @Operation(summary = "Approuver, rejeter ou suspendre une boutique",
            description = "Un refus ou une suspension exige un motif : c'est lui qui "
                    + "permet de corriger.")
    public Mono<BoutiqueResponse> deciderBoutique(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID boutiqueId,
            @Valid @RequestBody DecisionRequest decision) {
        return moderation.deciderBoutique(jeton.getSubject(), boutiqueId, decision);
    }

    @DeleteMapping("/boutiques/{boutiqueId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer DEFINITIVEMENT une boutique",
            description = "Efface la boutique, ses articles et ses pieces (cascade). "
                    + "Irreversible. Les commandes passees gardent leur copie figee.")
    public Mono<Void> supprimerBoutique(@AuthenticationPrincipal Jwt jeton,
                                        @PathVariable UUID boutiqueId) {
        return moderation.supprimerBoutique(jeton.getSubject(), boutiqueId);
    }

    // --------------------------------------------------------------- articles

    @GetMapping("/produits")
    @Operation(summary = "Les articles en attente")
    public Flux<ProduitResponse> produits(@RequestParam(required = false, defaultValue = "recent") String tri,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer taille) {
        boolean recent = !"ancien".equalsIgnoreCase(tri);
        return moderation.produitsAModerer(recent, pagination.page(page), pagination.taille(taille));
    }

    @GetMapping("/produits/filtrer")
    @Operation(summary = "Les articles, filtrables par statut/boutique/recherche",
            description = "Sans `statut` : tous statuts. Permet de revoir les articles "
                    + "APPROUVE et REJETE, pas seulement la file d'attente.")
    public Flux<ProduitResponse> produitsFiltres(
            @RequestParam(required = false) StatutModeration statut,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID boutique,
            @RequestParam(required = false, defaultValue = "recent") String tri,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        boolean recent = !"ancien".equalsIgnoreCase(tri);
        return moderation.produitsPourAdmin(statut, q, boutique, recent,
                pagination.page(page), pagination.taille(taille));
    }

    @PostMapping("/produits/{produitId}/decision")
    @Operation(summary = "Approuver ou rejeter un article")
    public Mono<ProduitResponse> deciderProduit(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @Valid @RequestBody DecisionRequest decision) {
        return moderation.deciderProduit(jeton.getSubject(), produitId, decision);
    }

    @PutMapping("/produits/{produitId}")
    @Operation(summary = "Corriger un article avant validation",
            description = "Le moderateur corrige nom, description, prix, rayon, "
                    + "caracteristiques et points-cles d'un article EN ATTENTE. "
                    + "L'article RESTE en attente : corriger n'est pas decider.")
    public Mono<ProduitResponse> corrigerProduit(
            @PathVariable UUID produitId, @Valid @RequestBody CorrectionProduitRequest correction) {
        return produits.corrigerProduit(produitId, correction);
    }

    @DeleteMapping("/produits/{produitId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer DEFINITIVEMENT un article",
            description = "Efface l'article et tout ce qui en depend (variantes, photos, "
                    + "caracteristiques, points-cles, mouvements de stock) par cascade. "
                    + "Irreversible. Les commandes passees gardent leur copie figee.")
    public Mono<Void> supprimerProduit(@AuthenticationPrincipal Jwt jeton,
                                       @PathVariable UUID produitId) {
        return moderation.supprimerProduit(jeton.getSubject(), produitId);
    }

    // ------------------------------------------------------------------ avis

    @GetMapping("/avis")
    @Operation(summary = "Les avis en attente")
    public Flux<AvisResponse> avis(@RequestParam(required = false, defaultValue = "recent") String tri,
                                   @RequestParam(required = false) Integer page,
                                   @RequestParam(required = false) Integer taille) {
        boolean recent = !"ancien".equalsIgnoreCase(tri);
        return moderation.avisAModerer(recent, pagination.page(page), pagination.taille(taille));
    }

    @GetMapping("/avis/filtrer")
    @Operation(summary = "Les avis, filtrables par statut",
            description = "Sans `statut` : tous statuts. Permet de revoir les avis "
                    + "APPROUVE et REJETE, pas seulement la file d'attente.")
    public Flux<AvisResponse> avisFiltres(
            @RequestParam(required = false) StatutModeration statut,
            @RequestParam(required = false, defaultValue = "recent") String tri,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        boolean recent = !"ancien".equalsIgnoreCase(tri);
        return moderation.avisPourAdmin(statut, recent, pagination.page(page), pagination.taille(taille));
    }

    @PutMapping("/avis/{avisId}")
    @Operation(summary = "Corriger le texte d'un avis avant validation",
            description = "Le moderateur corrige le commentaire (fautes d'orthographe). "
                    + "L'avis NE change PAS de statut : corriger n'est pas decider.")
    public Mono<AvisResponse> corrigerAvis(
            @PathVariable UUID avisId, @Valid @RequestBody CorrectionAvisRequest correction) {
        return moderation.corrigerAvis(avisId, correction.commentaire());
    }

    @PostMapping("/avis/{avisId}/decision")
    @Operation(summary = "Approuver ou rejeter un avis",
            description = "La note moyenne de l'article est recalculee : un avis approuve "
                    + "y entre, un avis rejete en sort.")
    public Mono<AvisResponse> deciderAvis(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID avisId,
            @Valid @RequestBody DecisionRequest decision) {
        return moderation.deciderAvis(jeton.getSubject(), avisId, decision);
    }

    // ------------------------------------------------------------ categories

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creer une categorie")
    public Mono<CategorieResponse> creerCategorie(@RequestParam String nom,
                                                  @RequestParam(required = false) UUID parent,
                                                  @RequestParam(required = false) Integer position,
                                                  @RequestParam(required = false) String icone,
                                                  @RequestParam(required = false) String couleur,
                                                  @RequestParam(required = false) String imageDocumentId) {
        return categories.creer(nom, parent, position, icone, couleur, imageDocumentId);
    }

    @PutMapping("/categories/{categorieId}")
    @Operation(summary = "Renommer, deplacer ou desactiver une categorie",
            description = "Le slug ne change PAS avec le nom : une URL publiee et "
                    + "indexee ne doit pas mourir sur une correction de libelle.")
    public Mono<CategorieResponse> modifierCategorie(
            @PathVariable UUID categorieId,
            @RequestParam(required = false) String nom,
            @RequestParam(required = false) Integer position,
            @RequestParam(required = false) Boolean actif,
            @RequestParam(required = false) String icone,
            @RequestParam(required = false) String couleur,
            @RequestParam(required = false) String imageDocumentId) {
        return categories.renommer(categorieId, nom, position, actif, icone, couleur, imageDocumentId);
    }

    @DeleteMapping("/categories/{categorieId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une categorie vide")
    public Mono<Void> supprimerCategorie(@PathVariable UUID categorieId) {
        return categories.supprimer(categorieId);
    }

    // -------------------------------------------------------------- marques

    @GetMapping("/marques")
    @Operation(summary = "Toutes les marques (gestion)",
            description = "Actives et inactives, pour que l'admin puisse reactiver une marque.")
    public reactor.core.publisher.Flux<MarqueResponse> listerMarques() {
        return marques.toutes();
    }

    @PostMapping("/marques")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creer une marque",
            description = "Nom + identite de vitrine (histoire, reseaux, video, logo, "
                    + "banniere). Le slug est derive du nom. Les liens sont valides "
                    + "strictement (schema http(s), hote exact en liste blanche).")
    public Mono<MarqueResponse> creerMarque(@Valid @RequestBody CreationMarqueRequest demande) {
        return marques.creer(demande);
    }

    @PutMapping("/marques/{marqueId}")
    @Operation(summary = "Modifier une marque",
            description = "Le slug ne change PAS avec le nom : une URL publiee et "
                    + "indexee ne doit pas mourir sur une correction de libelle.")
    public Mono<MarqueResponse> modifierMarque(@PathVariable UUID marqueId,
                                               @Valid @RequestBody MajMarqueRequest demande) {
        return marques.modifier(marqueId, demande);
    }

    @DeleteMapping("/marques/{marqueId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une marque",
            description = "Les articles qui la referencaient perdent leur marque "
                    + "(ON DELETE SET NULL) ; ils ne sont pas supprimes.")
    public Mono<Void> supprimerMarque(@PathVariable UUID marqueId) {
        return marques.supprimer(marqueId);
    }

    @PutMapping("/marques/{marqueId}/actif/{actif}")
    @Operation(summary = "Activer ou masquer une marque")
    public Mono<MarqueResponse> definirActifMarque(@PathVariable UUID marqueId,
                                                   @PathVariable boolean actif) {
        return marques.definirActif(marqueId, actif);
    }

    @PutMapping("/marques/{marqueId}/galerie")
    @Operation(summary = "Remplacer la galerie d'affiches d'une marque",
            description = "Etat complet et ordonne. Les fichiers vivent chez media-service ; "
                    + "seuls leurs identifiants arrivent ici.")
    public Mono<MarqueResponse> galerieMarque(@PathVariable UUID marqueId,
                                              @Valid @RequestBody GalerieMarqueRequest demande) {
        return marques.remplacerGalerie(marqueId, demande.documentIds());
    }
}
