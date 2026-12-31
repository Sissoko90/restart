package com.restart.market_service.web;

import com.restart.market_service.constants.CheminsDuMarche;
import com.restart.market_service.dto.request.AjustementStockRequest;
import com.restart.market_service.dto.request.CaracteristiqueRequest;
import com.restart.market_service.dto.request.CreationBoutiqueRequest;
import com.restart.market_service.dto.request.CreationProduitRequest;
import com.restart.market_service.dto.request.ImagesBoutiqueRequest;
import com.restart.market_service.dto.request.PhotoRequest;
import com.restart.market_service.dto.request.PieceJustificativeRequest;
import com.restart.market_service.dto.request.PointCleRequest;
import com.restart.market_service.dto.request.VarianteRequest;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.MouvementStockResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.dto.response.ProduitResponse;
import com.restart.market_service.dto.response.StatistiquesBoutique;
import com.restart.market_service.dto.response.StockLigneResponse;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.service.IBoutiqueService;
import com.restart.market_service.service.IProduitService;
import com.restart.market_service.service.StatistiquesBoutiqueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;

/**
 * L'espace boutique : le dossier, et les articles qu'on y vend.
 *
 * <h2>{@code /moi} et jamais {@code /{boutiqueId}}</h2>
 *
 * Toutes les operations du vendeur portent sur SA boutique, retrouvee par le
 * sujet du jeton. Accepter un identifiant de boutique en chemin obligerait a
 * verifier la propriete a chaque methode — et c'est l'oubli d'une seule de ces
 * verifications qui produit un acces direct a l'objet d'autrui.
 *
 * <p>La seule methode qui prenne un identifiant est la VITRINE, qui ne rend
 * qu'une boutique approuvee et sans son dossier administratif.
 */
@RestController
@RequestMapping(CheminsDuMarche.BOUTIQUES)
@Tag(name = "Boutique", description = "Le compte professionnel et ses articles")
public class BoutiqueController {

    private final IBoutiqueService boutiques;
    private final IProduitService produits;
    private final Pagination pagination;
    private final StatistiquesBoutiqueService statistiques;

    public BoutiqueController(IBoutiqueService boutiques, IProduitService produits,
                              Pagination pagination, StatistiquesBoutiqueService statistiques) {
        this.boutiques = boutiques;
        this.produits = produits;
        this.pagination = pagination;
        this.statistiques = statistiques;
    }

    // ---------------------------------------------------------------- dossier

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Ouvrir une boutique",
            description = "Le pays est lu chez user-service, jamais dans la demande : "
                    + "c'est lui qui determine a qui les articles seront visibles.")
    public Mono<BoutiqueResponse> ouvrir(@AuthenticationPrincipal Jwt jeton,
                                         @Valid @RequestBody CreationBoutiqueRequest demande) {
        return boutiques.ouvrir(jeton.getSubject(), demande);
    }

    @GetMapping("/moi")
    @Operation(summary = "Ma boutique, quel que soit son etat (204 si aucune)")
    public Mono<ResponseEntity<BoutiqueResponse>> mienne(@AuthenticationPrincipal Jwt jeton) {
        // 204 (et non 404) quand le compte n'a PAS de boutique : « ai-je une
        // boutique ? » est une question legitime posee a chaque chargement (menu
        // du compte, profil...), et la reponse « non » n'est pas une erreur. Un
        // 404 remplissait la console de tout compte sans boutique (admins,
        // acheteurs). Une VRAIE erreur (service indisponible...) garde son statut :
        // on ne transforme que le NOT_FOUND d'« aucune boutique ».
        return boutiques.mienne(jeton.getSubject())
                .map(ResponseEntity::ok)
                .onErrorResume(MarketException.class, erreur ->
                        erreur.getStatusCode().value() == HttpStatus.NOT_FOUND.value()
                                ? Mono.just(ResponseEntity.noContent().<BoutiqueResponse>build())
                                : Mono.error(erreur));
    }

    @GetMapping("/moi/stats")
    @Operation(summary = "Les chiffres de MA boutique",
            description = "Articles par statut, stock, avis et nouveaux articles par jour. "
                    + "Perimetre catalogue : les ventes vivent dans order-service.")
    public Mono<StatistiquesBoutique> statistiques(
            @AuthenticationPrincipal Jwt jeton,
            @RequestParam(name = "jours", defaultValue = "30") int jours) {
        int fenetre = Math.max(1, Math.min(jours, 365));
        return statistiques.pourLeVendeur(jeton.getSubject(), fenetre);
    }

    @PutMapping("/moi")
    @Operation(summary = "Modifier ma boutique",
            description = "Changer le RCCM ou le NIF renvoie la boutique en moderation : "
                    + "ce sont les pieces sur lesquelles la validation a porte.")
    public Mono<BoutiqueResponse> modifier(@AuthenticationPrincipal Jwt jeton,
                                           @Valid @RequestBody CreationBoutiqueRequest demande) {
        return boutiques.modifier(jeton.getSubject(), demande);
    }

    @PatchMapping("/moi/images")
    @Operation(summary = "Mettre a jour le logo et/ou la couverture",
            description = "Les images seules, enregistrees aussitot. N'exige pas le reste "
                    + "du dossier (ni description) et ne renvoie pas en moderation.")
    public Mono<BoutiqueResponse> images(@AuthenticationPrincipal Jwt jeton,
                                         @Valid @RequestBody ImagesBoutiqueRequest demande) {
        return boutiques.mettreAJourImages(jeton.getSubject(), demande);
    }

    @PatchMapping("/moi/vitrine")
    @Operation(summary = "Mettre a jour l'identite de vitrine",
            description = "Histoire, reseaux et video : enregistres aussitot, sans re-moderation. "
                    + "N'exige pas le reste du dossier.")
    public Mono<BoutiqueResponse> vitrineMoi(
            @AuthenticationPrincipal Jwt jeton,
            @Valid @RequestBody com.restart.market_service.dto.request.VitrineBoutiqueRequest demande) {
        return boutiques.mettreAJourVitrine(jeton.getSubject(), demande);
    }

    @PatchMapping("/moi/position")
    @Operation(summary = "Poser la position de la boutique",
            description = "Latitude/longitude du point d'ou partent les livraisons : enregistrees "
                    + "aussitot, sans re-moderation. Origine du calcul de frais par distance.")
    public Mono<BoutiqueResponse> positionMoi(
            @AuthenticationPrincipal Jwt jeton,
            @Valid @RequestBody com.restart.market_service.dto.request.PositionBoutiqueRequest demande) {
        return boutiques.mettreAJourPosition(jeton.getSubject(), demande);
    }

    @PatchMapping("/moi/galerie")
    @Operation(summary = "Remplacer la galerie d'affiches",
            description = "Etat complet et ordonne de la galerie. Les fichiers sont deposes chez "
                    + "media-service ; seuls leurs identifiants arrivent ici.")
    public Mono<BoutiqueResponse> galerieMoi(
            @AuthenticationPrincipal Jwt jeton,
            @Valid @RequestBody com.restart.market_service.dto.request.GalerieBoutiqueRequest demande) {
        return boutiques.mettreAJourGalerie(jeton.getSubject(), demande);
    }

    @PostMapping("/moi/pieces")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Rattacher une piece justificative",
            description = "Le fichier est depose chez media-service ; seul son "
                    + "identifiant arrive ici.")
    public Mono<Void> rattacher(@AuthenticationPrincipal Jwt jeton,
                                @Valid @RequestBody PieceJustificativeRequest demande) {
        return boutiques.rattacherUnePiece(jeton.getSubject(), demande);
    }

    @GetMapping("/{boutiqueId}")
    @Operation(summary = "La vitrine d'une boutique approuvee",
            description = "Sans RCCM ni NIF : un acheteur n'a pas a lire le dossier "
                    + "administratif d'un commercant.")
    public Mono<BoutiqueResponse> vitrine(@PathVariable UUID boutiqueId) {
        return boutiques.vitrine(boutiqueId);
    }

    @GetMapping
    @Operation(summary = "Les boutiques approuvees",
            description = "La liste publique des commerces valides, paginee, sans leur "
                    + "dossier administratif. Un visiteur ne voit que les boutiques "
                    + "APPROUVEE — meme critere que la vitrine.")
    public Mono<PageResponse<BoutiqueResponse>> lesBoutiques(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        return boutiques.lesBoutiques(pagination.page(page), pagination.taille(taille));
    }

    // --------------------------------------------------------------- articles

    @GetMapping("/moi/produits")
    @Operation(summary = "Mes articles, quel que soit leur etat de moderation")
    public Mono<PageResponse<ProduitResponse>> mesProduits(
            @AuthenticationPrincipal Jwt jeton,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        return produits.mesProduits(jeton.getSubject(), pagination.page(page),
                pagination.taille(taille));
    }

    @PostMapping("/moi/produits")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Creer un article",
            description = "L'article nait EN_ATTENTE : rien n'est publie sans moderation.")
    public Mono<ProduitResponse> creer(@AuthenticationPrincipal Jwt jeton,
                                       @Valid @RequestBody CreationProduitRequest demande) {
        return produits.creer(jeton.getSubject(), demande);
    }

    @PutMapping("/moi/produits/{produitId}")
    @Operation(summary = "Modifier un article",
            description = "Toute modification le renvoie en moderation : sans cela, il "
                    + "suffirait de faire approuver un article anodin puis de le remplacer.")
    public Mono<ProduitResponse> modifierProduit(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @Valid @RequestBody CreationProduitRequest demande) {
        return produits.modifier(jeton.getSubject(), produitId, demande);
    }

    @PutMapping("/moi/produits/{produitId}/photos")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remplacer la galerie",
            description = "Remplacement complet, ordre compris. Les fichiers vivent chez "
                    + "media-service ; seuls leurs identifiants arrivent ici.")
    public Mono<Void> photos(@AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
                             // Liste bornee : un corps non plafonne laisse un vendeur
                             // envoyer des dizaines de milliers d'elements et saturer
                             // memoire et base. Une galerie produit n'excede jamais 30 photos.
                             @Size(max = 30, message = "Au plus 30 photos par article")
                             @Valid @RequestBody List<PhotoRequest> photos) {
        return produits.remplacerLesPhotos(jeton.getSubject(), produitId, photos);
    }

    @PutMapping("/moi/produits/{produitId}/variantes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remplacer les declinaisons (couleur, taille, prix, stock)")
    public Mono<Void> variantes(@AuthenticationPrincipal Jwt jeton,
                                @PathVariable UUID produitId,
                                // Liste bornee (cf. photos) : au plus 200 declinaisons,
                                // soit bien plus que tout croisement couleur x taille reel.
                                @Size(max = 200, message = "Au plus 200 declinaisons par article")
                                @Valid @RequestBody List<VarianteRequest> variantes) {
        return produits.remplacerLesVariantes(jeton.getSubject(), produitId, variantes);
    }

    @PutMapping("/moi/produits/{produitId}/caracteristiques")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remplacer les caracteristiques libres")
    public Mono<Void> caracteristiques(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            // Liste bornee (cf. photos) : au plus 100 caracteristiques libres.
            @Size(max = 100, message = "Au plus 100 caracteristiques par article")
            @Valid @RequestBody List<CaracteristiqueRequest> caracteristiques) {
        return produits.remplacerLesCaracteristiques(jeton.getSubject(), produitId,
                caracteristiques);
    }

    @PutMapping("/moi/produits/{produitId}/points-cles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remplacer les points-cles (puces mises en avant)",
            description = "Contenu affiche sur la fiche : renvoie en moderation.")
    public Mono<Void> pointsCles(@AuthenticationPrincipal Jwt jeton,
                                 @PathVariable UUID produitId,
                                 // Liste bornee (cf. photos) : au plus 20 puces mises en avant.
                                 @Size(max = 20, message = "Au plus 20 points-cles par article")
                                 @Valid @RequestBody List<PointCleRequest> pointsCles) {
        return produits.remplacerLesPointsCles(jeton.getSubject(), produitId, pointsCles);
    }

    @PatchMapping("/moi/produits/{produitId}/actif")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Retirer ou remettre un article en vitrine",
            description = "Ne renvoie PAS en moderation : le contenu n'a pas change.")
    public Mono<Void> activation(@AuthenticationPrincipal Jwt jeton,
                                 @PathVariable UUID produitId,
                                 @RequestParam boolean actif) {
        return produits.changerLActivation(jeton.getSubject(), produitId, actif);
    }

    @PatchMapping("/moi/produits/{produitId}/promotion")
    @Operation(summary = "Mettre l'article en promotion (ou la retirer)",
            description = "Applique une baisse de `pourcentage` % a toutes les declinaisons "
                    + "(0 retire la promo). NE renvoie PAS en moderation : une promotion est une "
                    + "baisse de prix, pas un changement de contenu. Rend la fiche a jour.")
    public Mono<com.restart.market_service.dto.response.ProduitResponse> promotion(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @RequestParam(name = "pourcentage") int pourcentage) {
        // Bornes : une promo plausible (1..90 %), 0 pour retirer.
        int pct = Math.max(0, Math.min(90, pourcentage));
        return produits.definirPromotion(jeton.getSubject(), produitId, pct);
    }

    // ----------------------------------------------------------------- stock

    @PatchMapping("/moi/produits/{produitId}/variantes/{varianteId}/stock")
    @Operation(summary = "Ajuster le stock d'une declinaison (inventaire)",
            description = "Valeur absolue. NE renvoie PAS en moderation, et journalise la "
                    + "variation. Rend la ligne d'historique creee.")
    public Mono<MouvementStockResponse> ajusterStock(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @PathVariable UUID varianteId, @Valid @RequestBody AjustementStockRequest demande) {
        return produits.ajusterStock(jeton.getSubject(), produitId, varianteId, demande);
    }

    @PatchMapping("/moi/produits/{produitId}/variantes/{varianteId}/actif")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Activer ou desactiver une declinaison",
            description = "Ne renvoie PAS en moderation : le contenu n'a pas change.")
    public Mono<Void> activationVariante(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @PathVariable UUID varianteId, @RequestParam boolean actif) {
        return produits.changerActivationVariante(jeton.getSubject(), produitId, varianteId, actif);
    }

    @GetMapping("/moi/produits/{produitId}/variantes/{varianteId}/mouvements")
    @Operation(summary = "L'historique de stock d'une declinaison")
    public Mono<PageResponse<MouvementStockResponse>> mouvements(
            @AuthenticationPrincipal Jwt jeton, @PathVariable UUID produitId,
            @PathVariable UUID varianteId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer taille) {
        return produits.mouvements(jeton.getSubject(), produitId, varianteId,
                pagination.page(page), pagination.taille(taille));
    }

    @GetMapping("/moi/stock")
    @Operation(summary = "Le stock de toute la boutique, par declinaison",
            description = "Chaque ligne porte le nom du produit et le drapeau « stock faible ».")
    public Mono<List<StockLigneResponse>> stock(@AuthenticationPrincipal Jwt jeton) {
        return produits.stockDeLaBoutique(jeton.getSubject());
    }

    @DeleteMapping("/moi/produits/{produitId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer un article")
    public Mono<Void> supprimer(@AuthenticationPrincipal Jwt jeton,
                                @PathVariable UUID produitId) {
        return produits.supprimer(jeton.getSubject(), produitId);
    }
}
