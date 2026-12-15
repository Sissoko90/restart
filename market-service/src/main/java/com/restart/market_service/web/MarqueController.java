package com.restart.market_service.web;

import com.restart.market_service.constants.CheminsDuMarche;
import com.restart.market_service.dto.response.MarqueResponse;
import com.restart.market_service.service.IMarqueService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Les marques, en lecture.
 *
 * <p>Referentiel transverse aux boutiques, pose par l'administration et
 * CONSULTABLE SANS COMPTE : la liste des marques actives et la vitrine d'une
 * marque sont publiques (GET), comme l'arbre des categories. Rien ici ne depend
 * de qui regarde.
 */
@RestController
@RequestMapping(CheminsDuMarche.MARQUES)
@Tag(name = "Marques", description = "Le referentiel des marques")
public class MarqueController {

    private final IMarqueService marques;

    public MarqueController(IMarqueService marques) {
        this.marques = marques;
    }

    @GetMapping
    @Operation(summary = "Les marques actives",
            description = "Liste publique, ordonnee, logo et banniere signes.")
    public Flux<MarqueResponse> actives() {
        return marques.actives();
    }

    @GetMapping("/{marqueId}")
    @Operation(summary = "La vitrine d'une marque",
            description = "Son identite et sa galerie d'affiches (liens signes).")
    public Mono<MarqueResponse> vitrine(@PathVariable UUID marqueId) {
        return marques.vitrine(marqueId);
    }
}
