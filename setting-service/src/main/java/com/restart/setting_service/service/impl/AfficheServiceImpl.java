package com.restart.setting_service.service.impl;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.AfficheRequest;
import com.restart.setting_service.dto.response.AfficheResponse;
import com.restart.setting_service.entities.Affiche;
import com.restart.setting_service.repositories.AfficheRepository;
import com.restart.setting_service.service.IAfficheService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Les affiches de l'accueil (meme patron que les bannieres). */
@Service
@RequiredArgsConstructor
public class AfficheServiceImpl implements IAfficheService {

    private static final Set<String> TONS = Set.of("promo", "info", "warning");

    private final AfficheRepository affiches;
    private final ClientMedia media;

    @Override
    public Flux<AfficheResponse> aAfficher() {
        return affiches.aAfficher(LocalDateTime.now())
                .map(AfficheServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Flux<AfficheResponse> toutes() {
        return affiches.toutes()
                .map(AfficheServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    /**
     * Signe les images d'une liste d'affiches en UN appel media (fail-open :
     * carte vide = pas d'image, jamais une erreur).
     */
    private Mono<List<AfficheResponse>> signer(List<AfficheResponse> liste) {
        List<String> ids = liste.stream()
                .map(AfficheResponse::imageDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(ids).map(liens -> liste.stream()
                .map(a -> a.imageDocumentId() == null ? a : avecImageUrl(a, liens.get(a.imageDocumentId())))
                .toList());
    }

    private Mono<AfficheResponse> signerUne(AfficheResponse a) {
        return signer(List.of(a)).map(l -> l.get(0));
    }

    private static AfficheResponse avecImageUrl(AfficheResponse a, String url) {
        // Record immuable reconstruit a la main : on ne change QUE imageUrl, tous
        // les autres champs (dont statut/videoUrl/ciblage) sont reportes tels quels.
        return new AfficheResponse(a.id(), a.titre(), a.sousTitre(), a.lien(), a.ton(), a.actif(),
                a.ordre(), a.debut(), a.fin(), a.imageDocumentId(), url,
                a.statut(), a.videoUrl(), a.cibleCategorieId(), a.cibleMarqueId(),
                a.createdAt(), a.updatedAt());
    }

    @Override
    public Mono<AfficheResponse> creer(AfficheRequest demande) {
        LocalDateTime maintenant = LocalDateTime.now();
        Affiche a = Affiche.builder()
                .titre(demande.titre().trim())
                .sousTitre(vide(demande.sousTitre()))
                .lien(vide(demande.lien()))
                .ton(ton(demande.ton()))
                .actif(demande.actif() == null ? Boolean.TRUE : demande.actif())
                .ordre(demande.ordre() == null ? 0 : demande.ordre())
                .debut(demande.debut())
                .fin(demande.fin())
                .imageDocumentId(vide(demande.imageDocumentId()))
                .videoUrl(vide(demande.videoUrl()))
                .cibleCategorieId(demande.cibleCategorieId())
                .cibleMarqueId(demande.cibleMarqueId())
                .createdAt(maintenant)
                .updatedAt(maintenant)
                .build();
        return affiches.save(a).map(AfficheServiceImpl::versReponse).flatMap(this::signerUne);
    }

    @Override
    public Mono<AfficheResponse> modifier(UUID id, AfficheRequest demande) {
        return affiches.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(a -> {
                    a.setTitre(demande.titre().trim());
                    a.setSousTitre(vide(demande.sousTitre()));
                    a.setLien(vide(demande.lien()));
                    a.setTon(ton(demande.ton()));
                    a.setActif(demande.actif() == null ? a.getActif() : demande.actif());
                    a.setOrdre(demande.ordre() == null ? a.getOrdre() : demande.ordre());
                    a.setDebut(demande.debut());
                    a.setFin(demande.fin());
                    a.setImageDocumentId(vide(demande.imageDocumentId()));
                    a.setVideoUrl(vide(demande.videoUrl()));
                    a.setCibleCategorieId(demande.cibleCategorieId());
                    a.setCibleMarqueId(demande.cibleMarqueId());
                    a.setUpdatedAt(LocalDateTime.now());
                    return affiches.save(a);
                })
                .map(AfficheServiceImpl::versReponse)
                .flatMap(this::signerUne);
    }

    @Override
    public Mono<Void> supprimer(UUID id) {
        return affiches.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(affiches::delete);
    }

    private static String ton(String valeur) {
        return valeur != null && TONS.contains(valeur) ? valeur : "promo";
    }

    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    private static ResponseStatusException introuvable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Affiche introuvable");
    }

    private static AfficheResponse versReponse(Affiche a) {
        return new AfficheResponse(
                a.getId(), a.getTitre(), a.getSousTitre(), a.getLien(), a.getTon(),
                Boolean.TRUE.equals(a.getActif()), a.getOrdre() == null ? 0 : a.getOrdre(),
                a.getDebut(), a.getFin(), a.getImageDocumentId(), null,
                statut(a), a.getVideoUrl(), a.getCibleCategorieId(), a.getCibleMarqueId(),
                a.getCreatedAt(), a.getUpdatedAt());
    }

    /**
     * Statut DERIVE de la campagne, aligne sur {@code aAfficher}
     * (active = actif && debut <= now && fin > now) :
     * <ul>
     *   <li>{@code BROUILLON} si pas active ({@code actif} != true) ;</li>
     *   <li>sinon {@code TERMINE} si la fin est atteinte ({@code fin != null && fin <= now}) ;</li>
     *   <li>sinon {@code PROGRAMME} si le debut est a venir ({@code debut != null && debut > now}) ;</li>
     *   <li>sinon {@code ACTIF} (dans la fenetre).</li>
     * </ul>
     */
    private static String statut(Affiche a) {
        LocalDateTime now = LocalDateTime.now();
        if (!Boolean.TRUE.equals(a.getActif())) {
            return "BROUILLON";
        }
        if (a.getFin() != null && !a.getFin().isAfter(now)) {
            return "TERMINE";
        }
        if (a.getDebut() != null && a.getDebut().isAfter(now)) {
            return "PROGRAMME";
        }
        return "ACTIF";
    }
}
