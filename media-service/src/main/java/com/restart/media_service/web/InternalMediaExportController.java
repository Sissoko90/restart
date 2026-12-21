package com.restart.media_service.web;

import com.restart.media_service.service.StorageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.UUID;

/**
 * Stockage de l'archive d'export RGPD, pour l'orchestrateur (auth-service).
 *
 * <h2>Pourquoi un préfixe réservé et une signature bornée</h2>
 *
 * L'archive est rangée sous {@code exports/{subjectId}/...}. Le point de
 * signature ne signe QUE ce préfixe : un appelant interne, même compromis, ne
 * peut pas s'en servir pour obtenir un lien vers une pièce d'identité — exactement
 * la même borne que {@code InternalMediaController}, qui ne signe que les types
 * marqués publics. Ici, c'est le chemin qui borne, pas le type.
 *
 * <p>Deux contrôles protègent ce chemin, comme tout {@code /internal/**} : le
 * pair TCP privé ({@code GatewayAccessWebFilter}) et le secret partagé. Aucune
 * passerelle ne le route.
 */
@RestController
@RequestMapping(InternalMediaExportController.CHEMIN)
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Interne", description = "Appels de service à service. Non routé par la passerelle.")
public class InternalMediaExportController {

    static final String CHEMIN = "/internal/media/export";

    /** Le seul préfixe d'objet que le point de signature accepte. */
    private static final String PREFIXE = "exports/";

    /** Échéance courte : l'archive porte des données personnelles. */
    private static final Duration VALIDITE = Duration.ofMinutes(15);

    private final StorageService stockage;

    @PostMapping("/{subjectId}")
    @Operation(summary = "Déposer une archive d'export et obtenir son chemin de stockage")
    public Mono<StockageReponse> deposer(@PathVariable String subjectId,
                                         @RequestBody byte[] contenu) {
        String chemin = PREFIXE + subjectId + "/" + UUID.randomUUID() + ".json";
        return stockage.uploadFileFromBytes(chemin, contenu, "application/json")
                .map(StockageReponse::new);
    }

    @PostMapping("/lien")
    @Operation(summary = "Un lien signé frais vers une archive d'export déjà déposée")
    public Mono<ResponseEntity<LienReponse>> lien(@RequestBody DemandeLien demande) {
        String chemin = demande.chemin();
        // Borne de sécurité : on ne signe QUE les archives d'export. Refuser
        // tout le reste empêche de détourner ce point pour signer une pièce
        // d'identité. Le stockage ASSAINIT le chemin (FileNameSanitizer remplace
        // '/' par '_'), donc la clé réellement stockée commence par "exports_" :
        // on accepte les deux formes (logique et assainie).
        if (chemin == null
                || !(chemin.startsWith(PREFIXE) || chemin.startsWith("exports_"))) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        return stockage.genererLienSigne(chemin, VALIDITE)
                .map(url -> ResponseEntity.ok(new LienReponse(url)))
                // Vide = MinIO indisponible (repli local non signable) : 503, et
                // non 200, pour ne pas rendre un lien mort.
                .defaultIfEmpty(ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build());
    }

    /** Le chemin de stockage rendu après dépôt (après assainissement). */
    public record StockageReponse(String storagePath) {
    }

    /** Le chemin d'une archive à re-signer. */
    public record DemandeLien(String chemin) {
    }

    /** Le lien signé. */
    public record LienReponse(String url) {
    }
}
