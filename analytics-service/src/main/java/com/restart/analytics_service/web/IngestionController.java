package com.restart.analytics_service.web;

import com.restart.analytics_service.dto.request.EvenementRequest;
import com.restart.analytics_service.service.IngestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Ingestion d'evenements comportementaux (authentifie).
 *
 * <h2>Toujours 202, que l'evenement soit conserve ou non</h2>
 *
 * Le client ne doit pas savoir si l'evenement a ete stocke : ca revelerait l'etat
 * de consentement de la personne, et ferait du gate une sonde. On accuse
 * reception ({@code 202 Accepted}) dans les deux cas — conserve si le
 * consentement {@code analytics} est accorde, ignore sinon (fail-closed).
 *
 * <p>L'identite vient du JWT (jamais du corps) : le sujet est le {@code subject}
 * du jeton, pseudonymise cote serveur.
 */
@RestController
@RequestMapping("/analytics")
@Tag(name = "Ingestion", description = "Collecte d'evenements comportementaux, sous consentement.")
public class IngestionController {

    private final IngestionService ingestion;

    public IngestionController(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @PostMapping("/events")
    @Operation(summary = "Emettre un evenement comportemental (stocke si consentement accorde)")
    public Mono<ResponseEntity<Void>> emettre(
            @Valid @RequestBody EvenementRequest requete,
            @AuthenticationPrincipal String authUserId) {
        return ingestion.ingerer(requete, authUserId)
                .thenReturn(ResponseEntity.status(HttpStatus.ACCEPTED).<Void>build());
    }
}
