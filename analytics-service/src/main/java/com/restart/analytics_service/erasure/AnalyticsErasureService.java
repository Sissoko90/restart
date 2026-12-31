package com.restart.analytics_service.erasure;

import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import com.restart.analytics_service.repository.FaitAchatRepository;
import com.restart.analytics_service.service.PseudonymisationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Efface les donnees d'une personne detenues par analytics-service.
 *
 * <h2>Le pseudonyme est RECALCULE depuis le subjectId</h2>
 *
 * analytics ne stocke jamais l'identifiant en clair : il stocke son pseudonyme.
 * Pour effacer, on recalcule le MEME pseudonyme (HMAC stable) a partir du
 * subjectId recu, puis on supprime les lignes correspondantes. On SUPPRIME (pas
 * d'anonymisation) : rien ici n'est une ecriture comptable a conserver — les
 * evenements et faits d'achat analytiques sont de la donnee d'usage.
 *
 * <p>Idempotent : reemettre un effacement deja fait supprime zero ligne et rend 0,
 * sans erreur — ce qui laisse le listener rejouer sans risque un evenement non
 * acquitte.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AnalyticsErasureService {

    private final EvenementAnalytiqueRepository evenements;
    private final FaitAchatRepository faits;
    private final PseudonymisationService pseudo;

    /**
     * @return le nombre total de lignes supprimees (evenements + faits), pour le
     *         registre de preuve RGPD ({@code recordsErased}).
     */
    public Mono<Integer> erase(String subjectId) {
        String sujet = pseudo.pseudonymiser(subjectId);
        if (sujet == null) {
            return Mono.just(0);
        }
        return evenements.supprimerToutesPour(sujet)
                .zipWith(faits.supprimerToutesPour(sujet))
                .map(t -> (int) (t.getT1() + t.getT2()))
                .doOnSuccess(n -> log.info("{} ligne(s) analytics supprimee(s) pour {}", n, subjectId));
    }
}
