package com.restart.payment_service.service.impl;

import com.restart.payment_service.dto.request.MajFournisseurRequest;
import com.restart.payment_service.dto.response.FournisseurPublicResponse;
import com.restart.payment_service.dto.response.FournisseurResponse;
import com.restart.payment_service.entity.PaymentProvider;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.exception.ActivationRefuseeException;
import com.restart.payment_service.exception.FournisseurIntrouvableException;
import com.restart.payment_service.repository.PaymentProviderRepository;
import com.restart.payment_service.service.ConfigurationSecretsFournisseurs;
import com.restart.payment_service.service.IPolitiqueDePaiementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;

/**
 * Politique des fournisseurs : liste, activation/désactivation, défaut, ordre,
 * bornes de montant. Règle clé : on ne peut activer un fournisseur que si ses
 * SECRETS sont présents en environnement.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PolitiqueDePaiementServiceImpl implements IPolitiqueDePaiementService {

    private final PaymentProviderRepository repository;
    private final ConfigurationSecretsFournisseurs secrets;

    @Override
    public Flux<FournisseurResponse> listerTous() {
        return repository.findAllByOrderByOrdreAsc().map(this::versReponseAdmin);
    }

    @Override
    public Flux<FournisseurPublicResponse> listerActifs() {
        return repository.findAllByActifTrueOrderByOrdreAsc().map(this::versReponsePublique);
    }

    @Override
    public Mono<FournisseurResponse> majFournisseur(String code, MajFournisseurRequest demande) {
        // Le décodage du code est DIFFÉRÉ dans la chaîne (Mono.fromCallable) : un
        // code inconnu doit sortir comme erreur réactive, pas comme exception levée
        // à l'assemblage du Mono. Sinon l'appel lui-même échoue avant toute
        // souscription, et aucun opérateur en aval ne peut la traiter.
        return Mono.fromCallable(() -> parse(code))
                .flatMap(codeFournisseur -> repository.findById(codeFournisseur.name())
                        .switchIfEmpty(Mono.error(new FournisseurIntrouvableException(code)))
                        .flatMap(fournisseur -> appliquer(fournisseur, codeFournisseur, demande)))
                .flatMap(this::enregistrerEnRetirantLesAutresDefauts)
                .map(this::versReponseAdmin);
    }

    /** Applique la mise à jour partielle, en refusant une activation non configurée. */
    private Mono<PaymentProvider> appliquer(PaymentProvider fournisseur, CodeFournisseur code,
                                            MajFournisseurRequest demande) {
        if (Boolean.TRUE.equals(demande.getActif()) && !secrets.estConfigure(code)) {
            return Mono.error(new ActivationRefuseeException(code.name()));
        }
        if (demande.getActif() != null) {
            fournisseur.setActif(demande.getActif());
        }
        if (demande.getDefaut() != null) {
            fournisseur.setDefaut(demande.getDefaut());
        }
        if (demande.getOrdre() != null) {
            fournisseur.setOrdre(demande.getOrdre());
        }
        if (demande.getLibelle() != null) {
            fournisseur.setLibelle(demande.getLibelle());
        }
        if (demande.getMontantMin() != null) {
            fournisseur.setMontantMin(demande.getMontantMin());
        }
        if (demande.getMontantMax() != null) {
            fournisseur.setMontantMax(demande.getMontantMax());
        }
        fournisseur.setUpdatedAt(Instant.now());
        return Mono.just(fournisseur);
    }

    /**
     * Enregistre le fournisseur ; s'il devient le défaut, retire le défaut des
     * autres — un seul moyen de paiement par défaut à la fois.
     */
    private Mono<PaymentProvider> enregistrerEnRetirantLesAutresDefauts(PaymentProvider fournisseur) {
        if (!fournisseur.isDefaut()) {
            return repository.save(fournisseur);
        }
        return repository.findAllByOrderByOrdreAsc()
                .filter(autre -> !autre.getCode().equals(fournisseur.getCode()) && autre.isDefaut())
                .flatMap(autre -> {
                    autre.setDefaut(false);
                    autre.setUpdatedAt(Instant.now());
                    return repository.save(autre);
                })
                .then(repository.save(fournisseur));
    }

    private CodeFournisseur parse(String code) {
        try {
            return CodeFournisseur.valueOf(code);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new FournisseurIntrouvableException(code);
        }
    }

    private FournisseurResponse versReponseAdmin(PaymentProvider f) {
        CodeFournisseur code = CodeFournisseur.valueOf(f.getCode());
        return FournisseurResponse.builder()
                .code(f.getCode())
                .libelle(f.getLibelle())
                .actif(f.isActif())
                .defaut(f.isDefaut())
                .ordre(f.getOrdre())
                .devise(f.getDevise())
                .montantMin(f.getMontantMin())
                .montantMax(f.getMontantMax())
                .configure(secrets.estConfigure(code))
                .build();
    }

    private FournisseurPublicResponse versReponsePublique(PaymentProvider f) {
        return FournisseurPublicResponse.builder()
                .code(f.getCode())
                .libelle(f.getLibelle())
                .defaut(f.isDefaut())
                .ordre(f.getOrdre())
                .devise(f.getDevise())
                .montantMin(f.getMontantMin())
                .montantMax(f.getMontantMax())
                .build();
    }
}
