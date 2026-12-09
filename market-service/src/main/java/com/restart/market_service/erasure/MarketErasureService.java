package com.restart.market_service.erasure;

import com.restart.market_service.entities.Boutique;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.repository.AvisRepository;
import com.restart.market_service.repository.BoutiqueDocumentRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Efface les données personnelles d'une personne détenues par market-service.
 *
 * <h2>Deux natures de données, deux traitements</h2>
 *
 * <ul>
 *   <li><b>Les avis</b> sont supprimés : la note et le commentaire sont du texte
 *       libre écrit par la personne, qui peut contenir n'importe quelle donnée
 *       personnelle. Les scruter pour n'en retirer qu'une partie reviendrait à
 *       deviner. On supprime l'avis entier.</li>
 *   <li><b>La boutique</b> n'est PAS supprimée : ses produits sont référencés par
 *       des commandes (écritures financières à conserver). On écrase le contact
 *       personnel du vendeur — adresse, téléphone, RCCM, NIF — et on la passe en
 *       {@code SUSPENDUE} : une boutique sans propriétaire ne doit plus vendre, et
 *       son {@code auth_user_id} devient un jeton opaque une fois l'identité
 *       effacée dans auth-service. Ses documents (pièces justificatives) sont
 *       supprimés ici ; les fichiers eux-mêmes sont effacés par media-service.</li>
 * </ul>
 *
 * <p>Le nom de la boutique est conservé : c'est l'enseigne publique sous laquelle
 * des produits ont été vendus, pas une donnée de contact. Le supprimer casserait
 * l'affichage des commandes passées sans rien protéger de personnel.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MarketErasureService {

    private final BoutiqueRepository boutiqueRepository;
    private final BoutiqueDocumentRepository boutiqueDocumentRepository;
    private final AvisRepository avisRepository;

    /**
     * @return le nombre d'enregistrements effacés ou anonymisés (avis + boutique)
     */
    public Mono<Integer> erase(String subjectId) {
        return Mono.zip(effacerLesAvis(subjectId), anonymiserLaBoutique(subjectId))
                .map(t -> t.getT1() + t.getT2())
                .doOnSuccess(n -> log.info("{} enregistrement(s) effacé(s)/anonymisé(s) pour {}",
                        n, subjectId));
    }

    private Mono<Integer> effacerLesAvis(String subjectId) {
        return avisRepository.findByAuthUserId(subjectId)
                .collectList()
                .flatMap(avis -> avis.isEmpty()
                        ? Mono.just(0)
                        : avisRepository.deleteAll(avis).thenReturn(avis.size()));
    }

    private Mono<Integer> anonymiserLaBoutique(String subjectId) {
        return boutiqueRepository.findByAuthUserId(subjectId)
                .flatMap(boutique -> boutiqueDocumentRepository.deleteByBoutiqueId(boutique.getId())
                        .then(Mono.defer(() -> {
                            effacerContact(boutique);
                            return boutiqueRepository.save(boutique);
                        }))
                        .thenReturn(1))
                .defaultIfEmpty(0);
    }

    private void effacerContact(Boutique boutique) {
        boutique.setAdresse(null);
        boutique.setTelephone(null);
        boutique.setEmail(null);
        boutique.setRccm(null);
        boutique.setNif(null);
        // Une boutique sans propriétaire ne doit plus être visible ni vendre.
        boutique.setStatut(StatutBoutique.SUSPENDUE);
    }
}
