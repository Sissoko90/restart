package com.restart.market_service.web;

import com.restart.market_service.constants.CheminsDuMarche;
import com.restart.market_service.entities.RechercheTerme;
import com.restart.market_service.repository.RechercheTermeRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Les termes les plus recherchés, pour les suggestions sous la barre de
 * recherche. PUBLIC et en lecture seule : ce ne sont que des mots déjà tapés par
 * les visiteurs, comptés par {@code CatalogueController} au fil des recherches.
 */
@RestController
@RequestMapping(CheminsDuMarche.RECHERCHES)
@Tag(name = "Recherches")
public class RechercheController {

    /** Nombre de termes rendus par défaut, et plafond absolu. */
    private static final int DEFAUT = 8;
    private static final int MAXIMUM = 20;

    private final RechercheTermeRepository termes;

    public RechercheController(RechercheTermeRepository termes) {
        this.termes = termes;
    }

    @GetMapping("/top")
    @Operation(summary = "Les mots les plus recherchés",
            description = "Les termes réellement les plus saisis dans la recherche, "
                    + "du plus fréquent au moins. Alimente les suggestions de l'accueil.")
    public Mono<List<String>> top(@RequestParam(required = false) Integer n) {
        int limite = n == null || n < 1 ? DEFAUT : Math.min(n, MAXIMUM);
        // collectList : un Flux<String> se sérialiserait en valeurs concaténées
        // (« abc »), pas en tableau JSON. Le front attend ["a","b","c"].
        return termes.top(limite).map(RechercheTerme::getTerme).collectList();
    }
}
