package com.restart.setting_service.service.impl;

import com.restart.setting_service.client.ClientMedia;
import com.restart.setting_service.dto.request.BanniereRequest;
import com.restart.setting_service.dto.response.BanniereResponse;
import com.restart.setting_service.entities.Banniere;
import com.restart.setting_service.repositories.BanniereRepository;
import com.restart.setting_service.service.IBanniereService;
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

/** Les bannières promotionnelles. */
@Service
@RequiredArgsConstructor
public class BanniereServiceImpl implements IBanniereService {

    private static final Set<String> TONS = Set.of("promo", "info", "warning");

    private final BanniereRepository bannieres;
    private final ClientMedia media;

    @Override
    public Flux<BanniereResponse> aAfficher() {
        return bannieres.aAfficher(LocalDateTime.now())
                .map(BanniereServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Flux<BanniereResponse> toutes() {
        return bannieres.toutes()
                .map(BanniereServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    /**
     * Signe les images d'une liste de bannières en UN appel média (fail-open :
     * carte vide = pas d'image, jamais une erreur).
     */
    private Mono<List<BanniereResponse>> signer(List<BanniereResponse> liste) {
        List<String> ids = liste.stream()
                .map(BanniereResponse::imageDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(ids).map(liens -> liste.stream()
                .map(b -> b.imageDocumentId() == null ? b : avecImageUrl(b, liens.get(b.imageDocumentId())))
                .toList());
    }

    private Mono<BanniereResponse> signerUne(BanniereResponse b) {
        return signer(List.of(b)).map(l -> l.get(0));
    }

    private static BanniereResponse avecImageUrl(BanniereResponse b, String url) {
        return new BanniereResponse(b.id(), b.message(), b.lien(), b.ton(), b.actif(), b.ordre(),
                b.debut(), b.fin(), b.imageDocumentId(), url, b.createdAt(), b.updatedAt());
    }

    @Override
    public Mono<BanniereResponse> creer(BanniereRequest demande) {
        LocalDateTime maintenant = LocalDateTime.now();
        Banniere b = Banniere.builder()
                .message(demande.message().trim())
                .lien(vide(demande.lien()))
                .ton(ton(demande.ton()))
                .actif(demande.actif() == null ? Boolean.TRUE : demande.actif())
                .ordre(demande.ordre() == null ? 0 : demande.ordre())
                .debut(demande.debut())
                .fin(demande.fin())
                .imageDocumentId(vide(demande.imageDocumentId()))
                .createdAt(maintenant)
                .updatedAt(maintenant)
                .build();
        return bannieres.save(b).map(BanniereServiceImpl::versReponse).flatMap(this::signerUne);
    }

    @Override
    public Mono<BanniereResponse> modifier(UUID id, BanniereRequest demande) {
        return bannieres.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(b -> {
                    b.setMessage(demande.message().trim());
                    b.setLien(vide(demande.lien()));
                    b.setTon(ton(demande.ton()));
                    b.setActif(demande.actif() == null ? b.getActif() : demande.actif());
                    b.setOrdre(demande.ordre() == null ? b.getOrdre() : demande.ordre());
                    b.setDebut(demande.debut());
                    b.setFin(demande.fin());
                    b.setImageDocumentId(vide(demande.imageDocumentId()));
                    b.setUpdatedAt(LocalDateTime.now());
                    return bannieres.save(b);
                })
                .map(BanniereServiceImpl::versReponse)
                .flatMap(this::signerUne);
    }

    @Override
    public Mono<Void> supprimer(UUID id) {
        return bannieres.findById(id)
                .switchIfEmpty(Mono.error(introuvable()))
                .flatMap(bannieres::delete);
    }

    private static String ton(String valeur) {
        return valeur != null && TONS.contains(valeur) ? valeur : "promo";
    }

    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    private static ResponseStatusException introuvable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Bannière introuvable");
    }

    private static BanniereResponse versReponse(Banniere b) {
        // imageUrl reste nul en partie A : la signature media arrive avec les
        // images (partie B thèmes/hero), qui partageront le même mécanisme.
        return new BanniereResponse(
                b.getId(), b.getMessage(), b.getLien(), b.getTon(),
                Boolean.TRUE.equals(b.getActif()), b.getOrdre() == null ? 0 : b.getOrdre(),
                b.getDebut(), b.getFin(), b.getImageDocumentId(), null,
                b.getCreatedAt(), b.getUpdatedAt());
    }
}
