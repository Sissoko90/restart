package com.restart.market_service.service.impl;

import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.response.CategorieResponse;
import com.restart.market_service.entities.Categorie;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.mapper.MarketMapper;
import com.restart.market_service.repository.CategorieRepository;
import com.restart.market_service.service.ICategorieService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** L'arbre du catalogue. */
@Service
public class CategorieServiceImpl implements ICategorieService {

    private final CategorieRepository categories;
    private final ClientMedia media;

    public CategorieServiceImpl(CategorieRepository categories, ClientMedia media) {
        this.categories = categories;
        this.media = media;
    }

    @Override
    public Flux<CategorieResponse> enfantsDe(UUID parentId) {
        // On collecte le niveau pour signer TOUTES les images en UN appel a
        // media-service, comme la liste des boutiques : une signature par
        // categorie ferait autant d'allers-retours que de rayons.
        return categories.enfantsDe(parentId)
                .map(MarketMapper::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Mono<CategorieResponse> creer(String nom, UUID parentId, Integer position,
                                         String icone, String couleur, String imageDocumentId) {
        Categorie categorie = new Categorie();
        categorie.setNom(nom);
        categorie.setSlug(slug(nom));
        categorie.setParentId(parentId);
        categorie.setPosition(position == null ? 0 : position);
        categorie.setActif(Boolean.TRUE);
        categorie.setIcone(icone);
        categorie.setCouleur(couleur);
        categorie.setImageDocumentId(imageDocumentId == null || imageDocumentId.isBlank()
                ? null : imageDocumentId);
        return categories.save(categorie)
                .onErrorMap(DataIntegrityViolationException.class, collision ->
                        RefusExplique.etatIncompatible(
                                "Une categorie porte deja l'adresse « " + slug(nom)
                                        + " ». Le slug est unique sur tout l'arbre, "
                                        + "parce qu'une URL publique ne porte pas le "
                                        + "chemin de ses parents."))
                .map(MarketMapper::versReponse)
                .flatMap(this::signerUn);
    }

    @Override
    public Mono<CategorieResponse> renommer(UUID id, String nom, Integer position,
                                            Boolean actif, String icone, String couleur,
                                            String imageDocumentId) {
        return categories.findById(id)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(categorie -> {
                    if (nom != null && !nom.isBlank()) {
                        categorie.setNom(nom);
                        // Le SLUG ne change PAS avec le nom. Une URL publiee,
                        // indexee et partagee ne doit pas mourir parce qu'on a
                        // corrige une faute de frappe dans un libelle.
                    }
                    if (position != null) {
                        categorie.setPosition(position);
                    }
                    if (actif != null) {
                        categorie.setActif(actif);
                    }
                    // Patch partiel : on ne touche l'icône/la couleur/l'image
                    // que si fournies (chaîne vide = « effacer », pour revenir
                    // au rendu générique).
                    if (icone != null) {
                        categorie.setIcone(icone.isBlank() ? null : icone);
                    }
                    if (couleur != null) {
                        categorie.setCouleur(couleur.isBlank() ? null : couleur);
                    }
                    if (imageDocumentId != null) {
                        categorie.setImageDocumentId(imageDocumentId.isBlank() ? null : imageDocumentId);
                    }
                    return categories.save(categorie);
                })
                .map(MarketMapper::versReponse)
                .flatMap(this::signerUn);
    }

    /** Signe l'image d'une seule categorie (apres creation/modification). */
    private Mono<CategorieResponse> signerUn(CategorieResponse categorie) {
        return signer(List.of(categorie)).map(liste -> liste.get(0));
    }

    /**
     * Signe les images d'une liste de categories en UN appel. Fail-open :
     * {@link ClientMedia#liensSignes} rend une carte vide si media-service ne
     * repond pas, et l'image devient simplement nulle (la tuile retombe sur
     * l'icone + la teinte) plutot qu'une vitrine en panne.
     */
    private Mono<List<CategorieResponse>> signer(List<CategorieResponse> liste) {
        if (liste.isEmpty()) {
            return Mono.just(liste);
        }
        List<String> identifiants = liste.stream()
                .map(CategorieResponse::imageDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (identifiants.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(identifiants).map(liens -> liste.stream()
                .map(c -> c.imageDocumentId() == null ? c : c.avecImage(liens.get(c.imageDocumentId())))
                .toList());
    }

    @Override
    public Mono<Void> supprimer(UUID id) {
        return categories.findById(id)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(categories::delete)
                .onErrorMap(DataIntegrityViolationException.class, rattachee ->
                        RefusExplique.etatIncompatible(
                                "Cette categorie porte encore des sous-categories ou des "
                                        + "articles. Deplacez-les d'abord : la supprimer "
                                        + "en cascade retirerait du catalogue des articles "
                                        + "que personne n'a decide de retirer."));
    }

    /**
     * Le slug d'un nom.
     *
     * <p>Accents retires par decomposition Unicode plutot que par une table de
     * correspondance : une table oublie toujours une langue, et ce marche sert
     * plusieurs pays.
     */
    static String slug(String nom) {
        String sansAccent = Normalizer.normalize(nom, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        String propre = sansAccent.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return propre.isEmpty() ? "categorie" : propre;
    }
}
