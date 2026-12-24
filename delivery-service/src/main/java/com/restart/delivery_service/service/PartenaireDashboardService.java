package com.restart.delivery_service.service;

import com.restart.delivery_service.dto.response.FleetResponses.LivreurDetail;
import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.PartenaireResponses.StatsPartenaire;
import com.restart.delivery_service.dto.response.ReglementLigneResponse;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.enums.StatutLivraison;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.exception.DeliveryException;
import com.restart.delivery_service.repository.LivraisonRepository;
import com.restart.delivery_service.repository.LivreurRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import com.restart.delivery_service.repository.ReglementLigneRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Le tableau de bord du partenaire : ses missions, ses règlements, ses livreurs,
 * ses indicateurs.
 *
 * <h2>Porté par le partenaire du jeton, IDOR-safe</h2>
 *
 * L'identité vient toujours du {@code sub} : on résout le partenaire par
 * {@code authUserId}, puis on ne lit QUE ce qui porte son identifiant. Un
 * partenaire ne voit jamais les missions, règlements ou livreurs d'un autre. Un
 * compte qui n'est pas partenaire reçoit 404 — même règle que le portail livreur.
 */
@Service
public class PartenaireDashboardService {

    private static final int TAILLE_MAX = 200;

    private final PartenaireRepository partenaires;
    private final LivraisonRepository livraisons;
    private final ReglementLigneRepository reglements;
    private final LivreurRepository livreurs;

    public PartenaireDashboardService(PartenaireRepository partenaires,
                                      LivraisonRepository livraisons,
                                      ReglementLigneRepository reglements,
                                      LivreurRepository livreurs) {
        this.partenaires = partenaires;
        this.livraisons = livraisons;
        this.reglements = reglements;
        this.livreurs = livreurs;
    }

    /** Mes missions (PARTNER_MANAGED confiées à mon partenaire), paginées. */
    public Flux<LivraisonResponse> mesMissions(String sub, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        // Les missions portent les PII de l'acheteur (nom/téléphone/adresse) : on
        // exige un partenaire ACTIF — un partenaire suspendu ne doit plus les lire.
        return resoudreActif(sub).flatMapMany(p ->
                livraisons.findByPartenaireIdOrderByCreatedAtDesc(p.getId(), pageable))
                .map(LivraisonService::versLivraison);
    }

    /** Mes lignes de règlement (ce qui m'est dû / réglé), paginées. */
    public Flux<ReglementLigneResponse> mesReglements(String sub, int page, int taille) {
        PageRequest pageable = PageRequest.of(Math.max(0, page), borneTaille(taille));
        return resoudre(sub).flatMapMany(p ->
                reglements.findByPartenaireIdOrderByCreatedAtDesc(p.getId(), pageable))
                .map(LivraisonService::versReglement);
    }

    /** Mes livreurs (ceux rattachés à mon partenaire). */
    public Flux<LivreurDetail> mesLivreurs(String sub) {
        return resoudreActif(sub).flatMapMany(p ->
                livreurs.findByPartenaireIdOrderByCreatedAtDesc(p.getId()))
                .map(FleetService::versLivreurDetail);
    }

    /** Mes indicateurs agrégés. */
    public Mono<StatsPartenaire> mesStats(String sub) {
        return resoudre(sub).flatMap(p -> Mono.zip(
                        livraisons.countByPartenaireId(p.getId()),
                        livraisons.countByPartenaireIdAndStatut(p.getId(), StatutLivraison.LIVREE),
                        livraisons.compterEnCoursDuPartenaire(p.getId()),
                        livreurs.countByPartenaireId(p.getId()),
                        reglements.countByPartenaireIdAndStatut(p.getId(), "A_REGLER"),
                        reglements.sommeNetAReglerDuPartenaire(p.getId()))
                .map(t -> new StatsPartenaire(
                        t.getT1(), t.getT2(), t.getT3(), t.getT4(), t.getT5(), t.getT6())));
    }

    /**
     * Le partenaire APPROUVÉ de l'appelant, ou 404.
     *
     * Exister ne suffit pas : une adhésion EN_ATTENTE ou REFUSÉE, ou un dossier
     * anonymisé (RGPD), n'ouvre pas le tableau de bord. On rend 404 dans tous ces
     * cas — même règle opaque que le portail livreur (on ne dit pas « refusé »,
     * on dit « rien à voir »). Les règlements et indicateurs restent lisibles même
     * suspendu : le partenaire doit pouvoir constater ce qui lui est dû.
     */
    private Mono<Partenaire> resoudre(String sub) {
        return partenaires.findByAuthUserId(sub)
                .filter(p -> p.getStatut() == StatutPartenaire.APPROUVE && p.getAnonymiseLe() == null)
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    /**
     * Le partenaire approuvé ET ACTIF de l'appelant, ou 404.
     *
     * Porte les lectures sensibles (missions avec PII de l'acheteur, liste des
     * livreurs) : un partenaire suspendu (actif = FALSE) ne reçoit plus d'offres
     * et ne doit plus lire les coordonnées des clients de ses anciennes courses.
     */
    private Mono<Partenaire> resoudreActif(String sub) {
        return resoudre(sub)
                .filter(p -> Boolean.TRUE.equals(p.getActif()))
                .switchIfEmpty(Mono.error(DeliveryException.introuvable()));
    }

    private static int borneTaille(int taille) {
        return Math.max(1, Math.min(TAILLE_MAX, taille));
    }
}
