package com.restart.auth_service.service.impl;

import com.restart.auth_service.service.IMotDePasseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Seul detenteur du {@code PasswordEncoder}.
 *
 * <p>Voir {@link IMotDePasseService} pour la mesure et le raisonnement.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MotDePasseServiceImpl implements IMotDePasseService {

    private final PasswordEncoder passwordEncoder;

    /**
     * Un mot de passe quelconque, jamais celui d'un compte : il ne sert qu'a
     * fabriquer l'empreinte factice une fois.
     */
    private static final String MOT_DE_PASSE_FACTICE =
            "mot-de-passe-inexistant-pour-egaliser-le-temps";

    /**
     * L'empreinte factice, calculee une SEULE fois et reutilisee.
     *
     * <p>{@code cache()} retient le premier resultat : le cout BCrypt de la
     * fabrication n'est paye qu'au premier appel. La lambda de {@link #chiffrer}
     * lit {@code passwordEncoder} a la SOUSCRIPTION, pas a la construction, donc
     * ce champ initialise sans risque alors que l'injection n'est pas finie.
     */
    private final Mono<String> empreinteFactice =
            chiffrer(MOT_DE_PASSE_FACTICE).cache();

    @Override
    public Mono<Boolean> correspond(String motDePasseEnClair, String empreinte) {
        if (motDePasseEnClair == null || empreinte == null) {
            // Ni erreur ni exception : un compte sans mot de passe — cree par
            // OAuth2 ou par la biometrie — doit echouer la comparaison de la
            // meme façon qu'un mot de passe faux. Lever ici produirait un 500
            // sur ces comptes, ce qui les designerait.
            return Mono.just(false);
        }
        return Mono.fromCallable(() -> passwordEncoder.matches(motDePasseEnClair, empreinte))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<String> chiffrer(String motDePasseEnClair) {
        return Mono.fromCallable(() -> passwordEncoder.encode(motDePasseEnClair))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<Void> egaliserLeTemps(String motDePasseEnClair) {
        // On compare le mot de passe presente a l'empreinte bidon : meme calcul
        // qu'une vraie verification, meme cout en temps. Le resultat est jete —
        // c'est le TEMPS qu'on egalise, pas la decision (deja prise : refus).
        return empreinteFactice
                .flatMap(empreinte -> correspond(motDePasseEnClair, empreinte))
                .then();
    }
}
