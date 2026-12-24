package com.restart.auth_service.service;

import com.restart.auth_service.dto.response.EtatExportResponse;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Export des données personnelles d'une personne (droit d'accès, RGPD art. 15).
 *
 * <p>Pendant du droit à l'effacement : là où l'effacement détruit, l'export
 * rassemble. L'orchestrateur tire un fragment de chaque service source, les
 * assemble en une archive déposée dans media-service, et consigne au registre
 * ce qui a pu être collecté.
 */
public interface IAccountExportService {

    /**
     * Enregistre la demande et lance l'assemblage en arrière-plan.
     *
     * @param subjectId   identifiant du porteur
     * @param requestedBy qui déclenche (ici, la personne elle-même)
     * @return l'identifiant de la demande, à interroger jusqu'à l'état PRET
     */
    Mono<UUID> demanderExport(String subjectId, String requestedBy, String code,
                              com.restart.auth_service.dto.ContexteDeSecurite contexte);

    /**
     * État d'avancement, réservé au porteur de la demande.
     *
     * @return vide si la demande est inconnue ou n'appartient pas à l'appelant
     */
    Mono<EtatExportResponse> etat(String requestId, String appelant);

    /**
     * Un lien de téléchargement frais, réservé au porteur, et seulement si
     * l'archive est prête.
     *
     * @return vide si la demande n'appartient pas à l'appelant, ou n'est pas prête
     */
    Mono<String> lienDeTelechargement(String requestId, String appelant);
}
