package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.NiveauDemande;
import com.restart.geo_service.dto.request.OuvrirPaysRequest;
import com.restart.geo_service.dto.response.NiveauResponse;
import com.restart.geo_service.dto.response.PaysResponse;
import com.restart.geo_service.entities.Pays;
import com.restart.geo_service.entities.PaysNiveau;
import com.restart.geo_service.repository.PaysNiveauRepository;
import com.restart.geo_service.repository.PaysRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

/**
 * Ouverture des pays et lecture de leur structure. C'est ici que vit le « sans
 * code » : ouvrir un pays = écrire des lignes (pays + niveaux), rien d'autre.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaysService {

    private final PaysRepository pays;
    private final PaysNiveauRepository niveaux;

    /** Ouvre un pays (le crée ou le reconfigure) avec sa hiérarchie de niveaux. */
    public Mono<PaysResponse> ouvrir(OuvrirPaysRequest req) {
        String code = req.code().trim().toUpperCase();
        return pays.findById(code)
                .flatMap(existant -> {
                    appliquer(existant, req);
                    existant.prepareForSave();
                    return pays.save(existant);
                })
                .switchIfEmpty(Mono.defer(() -> {
                    Pays p = new Pays();
                    p.setCode(code);
                    appliquer(p, req);
                    p.prepareForSave();
                    return pays.save(p);
                }))
                .flatMap(p -> remplacerNiveaux(code, req.niveaux()).thenReturn(p))
                .flatMap(this::versReponse)
                .doOnSuccess(r -> log.info("Pays ouvert/configuré : {}", code));
    }

    /** Les pays actifs + leur structure, pour le formulaire d'adresse du front. */
    public Mono<List<PaysResponse>> listerActifs() {
        return pays.findByActifTrueOrderByNom().flatMap(this::versReponse).collectList();
    }

    private void appliquer(Pays p, OuvrirPaysRequest req) {
        p.setNom(req.nom());
        p.setActif(true);
        p.setIndicatifTel(req.indicatifTel());
        p.setDevise(req.devise());
    }

    private Mono<Void> remplacerNiveaux(String code, List<NiveauDemande> demandes) {
        List<PaysNiveau> aPoser = new ArrayList<>();
        int position = 1;
        for (NiveauDemande d : demandes) {
            PaysNiveau n = new PaysNiveau();
            n.setPaysCode(code);
            n.setPosition(position++);
            n.setLibelle(d.libelle());
            n.setObligatoire(d.obligatoire());
            n.prepareForSave();
            aPoser.add(n);
        }
        // Remplacement complet : on efface puis on réinsère, pour que reconfigurer
        // un pays reflète exactement la demande (pas de niveau fantôme).
        return niveaux.deleteByPaysCode(code)
                .thenMany(Flux.fromIterable(aPoser).flatMap(niveaux::save))
                .then();
    }

    private Mono<PaysResponse> versReponse(Pays p) {
        return niveaux.findByPaysCodeOrderByPosition(p.getCode())
                .map(n -> new NiveauResponse(n.getPosition(), n.getLibelle(),
                        Boolean.TRUE.equals(n.getObligatoire())))
                .collectList()
                .map(liste -> new PaysResponse(p.getCode(), p.getNom(),
                        p.getIndicatifTel(), p.getDevise(), liste));
    }
}
