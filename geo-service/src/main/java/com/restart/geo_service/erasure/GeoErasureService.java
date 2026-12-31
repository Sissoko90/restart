package com.restart.geo_service.erasure;

import com.restart.geo_service.repository.AdresseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Efface les données personnelles d'une personne détenues par geo-service.
 *
 * <h2>geo ne détient qu'une chose nominative : le carnet d'adresses</h2>
 *
 * Les zones, pays et unités administratives sont du référentiel, pas de la
 * donnée personnelle. Le seul porteur de PII est {@code adresse} (destinataire,
 * téléphone, ligne, repère, coordonnées exactes). On le <b>supprime</b> — pas
 * d'anonymisation : rien ici n'est une écriture comptable à conserver, à la
 * différence des missions de delivery ou des commandes d'order.
 *
 * <p>Idempotent : réémettre un effacement déjà fait supprime zéro ligne et rend
 * un compte de 0, sans erreur — ce qui permet au listener de rejouer sans risque
 * un événement non acquitté.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GeoErasureService {

    private final AdresseRepository adresses;

    /**
     * @return le nombre d'adresses supprimées, pour le registre de preuve RGPD
     *         ({@code recordsErased}).
     */
    public Mono<Integer> erase(String subjectId) {
        return adresses.supprimerToutesPour(subjectId)
                .map(Long::intValue)
                .doOnSuccess(n -> log.info("{} adresse(s) supprimée(s) pour {}", n, subjectId));
    }
}
