package com.restart.setting_service.service.impl;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.CreationEvenementRequest;
import com.restart.setting_service.dto.request.JourneesRequest;
import com.restart.setting_service.dto.request.MajEvenementRequest;
import com.restart.setting_service.dto.response.EvenementResponse;
import com.restart.setting_service.dto.response.JourneeResponse;
import com.restart.setting_service.entities.Evenement;
import com.restart.setting_service.entities.JourneeEvenement;
import com.restart.setting_service.repositories.EvenementRepository;
import com.restart.setting_service.repositories.JourneeEvenementRepository;
import com.restart.setting_service.service.IEvenementService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Les evenements commerciaux et leur calendrier (meme patron que l'affiche).
 *
 * <p>Images (evenement + journees) signees via media-service en UN appel batch,
 * fail-open : une panne rend une carte vide, l'image devient nulle, jamais une
 * erreur. Le slug est derive du nom et rendu unique par suffixe (-2, -3…) ; il
 * ne change PAS au renommage (une URL publiee ne doit pas mourir).
 */
@Service
@RequiredArgsConstructor
public class EvenementServiceImpl implements IEvenementService {

    private final EvenementRepository evenements;
    private final JourneeEvenementRepository journees;
    private final ClientMedia media;

    // ================================================================
    // LECTURE PUBLIQUE
    // ================================================================

    @Override
    public Flux<EvenementResponse> actifs() {
        return evenements.actifs()
                .map(EvenementServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signerListe(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Mono<EvenementResponse> parSlug(String slug) {
        return evenements.findBySlug(slug)
                // 404 indistinct : un evenement inactif est aussi « introuvable »
                // pour le public, il n'existe pas tant qu'il n'est pas publie.
                .filter(e -> Boolean.TRUE.equals(e.getActif()))
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(e -> avecJournees(e, true));
    }

    @Override
    public Flux<EvenementResponse> toutes() {
        return evenements.toutes()
                .map(EvenementServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signerListe(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Mono<EvenementResponse> parId(UUID id) {
        return evenements.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                // `false` = toutes les journees (inactives comprises) : l'admin
                // edite l'etat complet, pas seulement ce qui est publie.
                .flatMap(e -> avecJournees(e, false));
    }

    // ================================================================
    // ADMINISTRATION
    // ================================================================

    @Override
    public Mono<EvenementResponse> creer(CreationEvenementRequest demande) {
        LocalDateTime maintenant = LocalDateTime.now();
        return slugUnique(demande.nom())
                .flatMap(slug -> {
                    Evenement e = Evenement.builder()
                            .nom(demande.nom().trim())
                            .slug(slug)
                            .description(vide(demande.description()))
                            .debut(demande.debut())
                            .fin(demande.fin())
                            .imageDocumentId(vide(demande.imageDocumentId()))
                            .actif(demande.actif() == null ? Boolean.TRUE : demande.actif())
                            .position(demande.position() == null ? 0 : demande.position())
                            .createdAt(maintenant)
                            .updatedAt(maintenant)
                            .build();
                    return evenements.save(e);
                })
                .map(EvenementServiceImpl::versReponse)
                .flatMap(this::signerUn);
    }

    @Override
    public Mono<EvenementResponse> modifier(UUID id, MajEvenementRequest demande) {
        return evenements.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(e -> {
                    // Le NOM change ; le SLUG, non : une adresse publiee ne meurt
                    // pas sur une correction (comme marque/categorie).
                    e.setNom(demande.nom().trim());
                    e.setDescription(vide(demande.description()));
                    e.setDebut(demande.debut());
                    e.setFin(demande.fin());
                    e.setImageDocumentId(vide(demande.imageDocumentId()));
                    e.setActif(demande.actif() == null ? e.getActif() : demande.actif());
                    e.setPosition(demande.position() == null ? e.getPosition() : demande.position());
                    e.setUpdatedAt(LocalDateTime.now());
                    return evenements.save(e);
                })
                .map(EvenementServiceImpl::versReponse)
                .flatMap(this::signerUn);
    }

    @Override
    public Mono<Void> supprimer(UUID id) {
        return evenements.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                // La contrainte ON DELETE CASCADE efface les journees ; on la
                // double d'un effacement explicite au cas ou le schema reactif
                // ne propage pas la cascade cote base.
                .flatMap(e -> journees.deleteByEvenementId(id)
                        .then(evenements.delete(e)));
    }

    @Override
    public Mono<EvenementResponse> definirActif(UUID id, boolean actif) {
        return evenements.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(e -> {
                    e.setActif(actif);
                    e.setUpdatedAt(LocalDateTime.now());
                    return evenements.save(e);
                })
                .map(EvenementServiceImpl::versReponse)
                .flatMap(this::signerUn);
    }

    @Override
    public Mono<EvenementResponse> remplacerJournees(UUID id, JourneesRequest demande) {
        List<JourneesRequest.JourneeItem> items = demande == null || demande.journees() == null
                ? List.of() : demande.journees();
        return evenements.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                // Remplacement COMPLET : on efface tout puis on reinsere l'etat
                // voulu (ordre compris), comme la galerie d'une marque.
                .flatMap(e -> journees.deleteByEvenementId(id)
                        .thenMany(Flux.fromIterable(items).index())
                        .map(paire -> versEntite(id, paire.getT2(), paire.getT1().intValue()))
                        .collectList()
                        .flatMapMany(journees::saveAll)
                        .then(Mono.just(e)))
                // On renvoie l'etat complet (journees comprises, inactives aussi :
                // l'ecran d'admin doit revoir exactement ce qu'il vient de poser).
                .flatMap(e -> avecJournees(e, false));
    }

    // ================================================================
    // SIGNATURE DES IMAGES (groupee, fail-open)
    // ================================================================

    /** Signe l'image d'un seul evenement (journees vides). */
    private Mono<EvenementResponse> signerUn(EvenementResponse e) {
        return signerListe(List.of(e)).map(l -> l.get(0));
    }

    /** Signe les images de toute une liste d'evenements, en UN appel media. */
    private Mono<List<EvenementResponse>> signerListe(List<EvenementResponse> liste) {
        List<String> ids = liste.stream()
                .map(EvenementResponse::imageDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(ids).map(liens -> liste.stream()
                .map(e -> e.imageDocumentId() == null ? e : avecImageUrl(e, liens.get(e.imageDocumentId())))
                .toList());
    }

    /**
     * Charge les journees d'un evenement et signe TOUTES les images (evenement
     * + journees) en UN seul appel media (fail-open).
     *
     * @param actifSeules vrai pour le public (journees actives seules), faux
     *                    pour l'admin (toutes, pour revoir ce qui a ete pose).
     */
    private Mono<EvenementResponse> avecJournees(Evenement e, boolean actifSeules) {
        return journees.findByEvenementIdOrderByOrdreAscJourAsc(e.getId())
                .filter(j -> !actifSeules || Boolean.TRUE.equals(j.getActif()))
                .map(EvenementServiceImpl::versReponse)
                .collectList()
                .flatMap(listeJournees -> {
                    EvenementResponse ev = versReponse(e);
                    List<String> ids = Stream.concat(
                                    Stream.of(ev.imageDocumentId()),
                                    listeJournees.stream().map(JourneeResponse::imageDocumentId))
                            .filter(Objects::nonNull)
                            .distinct()
                            .toList();
                    if (ids.isEmpty()) {
                        return Mono.just(avecJourneesPosees(ev, listeJournees));
                    }
                    return media.liensSignes(ids).map(liens -> {
                        List<JourneeResponse> signees = listeJournees.stream()
                                .map(j -> j.imageDocumentId() == null
                                        ? j : avecImageUrl(j, liens.get(j.imageDocumentId())))
                                .toList();
                        EvenementResponse evSigne = ev.imageDocumentId() == null
                                ? ev : avecImageUrl(ev, liens.get(ev.imageDocumentId()));
                        return avecJourneesPosees(evSigne, signees);
                    });
                });
    }

    // ================================================================
    // SLUG
    // ================================================================

    /** Derive un slug du nom et le rend unique (suffixe -2, -3… en cas de collision). */
    private Mono<String> slugUnique(String nom) {
        String base = slug(nom);
        return libre(base, base, 2);
    }

    private Mono<String> libre(String base, String candidat, int prochain) {
        return evenements.findBySlug(candidat)
                .flatMap(existant -> libre(base, base + "-" + prochain, prochain + 1))
                .switchIfEmpty(Mono.just(candidat));
    }

    /**
     * Le slug d'un nom. Accents retires par decomposition Unicode (une table de
     * correspondance oublie toujours une langue, et ce marche sert plusieurs pays).
     */
    static String slug(String nom) {
        String sansAccent = Normalizer.normalize(nom, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        String propre = sansAccent.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return propre.isEmpty() ? "evenement" : propre;
    }

    // ================================================================
    // AIDES
    // ================================================================

    private static EvenementResponse avecImageUrl(EvenementResponse e, String url) {
        return new EvenementResponse(e.id(), e.nom(), e.slug(), e.description(),
                e.debut(), e.fin(), e.imageDocumentId(), url, e.statut(), e.actif(),
                e.position(), e.createdAt(), e.updatedAt(), e.journees());
    }

    private static EvenementResponse avecJourneesPosees(EvenementResponse e, List<JourneeResponse> journees) {
        return new EvenementResponse(e.id(), e.nom(), e.slug(), e.description(),
                e.debut(), e.fin(), e.imageDocumentId(), e.imageUrl(), e.statut(), e.actif(),
                e.position(), e.createdAt(), e.updatedAt(), journees);
    }

    private static JourneeResponse avecImageUrl(JourneeResponse j, String url) {
        return new JourneeResponse(j.id(), j.evenementId(), j.jour(), j.jourFin(),
                j.titre(), j.description(), j.lien(), j.cibleCategorieId(), j.cibleMarqueId(),
                j.imageDocumentId(), url, j.actif(), j.ordre());
    }

    private JourneeEvenement versEntite(UUID evenementId, JourneesRequest.JourneeItem item, int rang) {
        LocalDateTime maintenant = LocalDateTime.now();
        return JourneeEvenement.builder()
                .evenementId(evenementId)
                .jour(item.jour())
                .jourFin(item.jourFin())
                .titre(vide(item.titre()))
                .description(vide(item.description()))
                .lien(vide(item.lien()))
                .cibleCategorieId(item.cibleCategorieId())
                .cibleMarqueId(item.cibleMarqueId())
                .imageDocumentId(vide(item.imageDocumentId()))
                .actif(item.actif() == null ? Boolean.TRUE : item.actif())
                // L'ordre VOULU prime ; a defaut, le rang dans la liste envoyee.
                .ordre(item.ordre() == null ? rang : item.ordre())
                .createdAt(maintenant)
                .updatedAt(maintenant)
                .build();
    }

    private static EvenementResponse versReponse(Evenement e) {
        return new EvenementResponse(
                e.getId(), e.getNom(), e.getSlug(), e.getDescription(),
                e.getDebut(), e.getFin(), e.getImageDocumentId(), null,
                statut(e), Boolean.TRUE.equals(e.getActif()),
                e.getPosition() == null ? 0 : e.getPosition(),
                e.getCreatedAt(), e.getUpdatedAt(), new ArrayList<>());
    }

    private static JourneeResponse versReponse(JourneeEvenement j) {
        return new JourneeResponse(
                j.getId(), j.getEvenementId(), j.getJour(), j.getJourFin(),
                j.getTitre(), j.getDescription(), j.getLien(),
                j.getCibleCategorieId(), j.getCibleMarqueId(),
                j.getImageDocumentId(), null,
                Boolean.TRUE.equals(j.getActif()), j.getOrdre() == null ? 0 : j.getOrdre());
    }

    /**
     * Statut DERIVE, aligne sur l'affiche :
     * <ul>
     *   <li>{@code BROUILLON} si {@code actif} != true ;</li>
     *   <li>sinon {@code TERMINE} si la fin est atteinte ({@code fin != null && fin <= now}) ;</li>
     *   <li>sinon {@code PROGRAMME} si le debut est a venir ({@code debut != null && debut > now}) ;</li>
     *   <li>sinon {@code ACTIF}.</li>
     * </ul>
     */
    private static String statut(Evenement e) {
        LocalDateTime now = LocalDateTime.now();
        if (!Boolean.TRUE.equals(e.getActif())) {
            return "BROUILLON";
        }
        if (e.getFin() != null && !e.getFin().isAfter(now)) {
            return "TERMINE";
        }
        if (e.getDebut() != null && e.getDebut().isAfter(now)) {
            return "PROGRAMME";
        }
        return "ACTIF";
    }

    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    private static ResponseStatusException introuvable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Evenement introuvable");
    }
}
