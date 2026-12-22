package com.restart.geo_service.web;

import com.restart.geo_service.dto.request.AdresseRequest;
import com.restart.geo_service.dto.response.AdresseResponse;
import com.restart.geo_service.service.AdresseService;
import com.restart.geo_service.util.AppelantGeo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Les adresses de la personne elle-même. L'identité vient du JWT (jamais du
 * corps) : on ne peut créer/lister que SES propres adresses.
 */
@RestController
@RequestMapping("/geo/adresses")
@RequiredArgsConstructor
@Tag(name = "Adresses", description = "Adresses de livraison de la personne")
public class AdresseController {

    private final AdresseService adresseService;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Lister mes adresses")
    public Mono<List<AdresseResponse>> mesAdresses() {
        return AppelantGeo.identifiant().flatMap(adresseService::lister);
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Ajouter une adresse (validée selon le pays)")
    public Mono<AdresseResponse> ajouter(@Valid @RequestBody AdresseRequest requete) {
        return AppelantGeo.identifiant().flatMap(id -> adresseService.creer(id, requete));
    }

    @PutMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Modifier une de mes adresses")
    public Mono<AdresseResponse> modifier(@PathVariable String id,
                                          @Valid @RequestBody AdresseRequest requete) {
        return AppelantGeo.identifiant().flatMap(auth -> adresseService.modifier(auth, id, requete));
    }

    @PostMapping("/{id}/defaut")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Faire de cette adresse mon adresse par défaut")
    public Mono<AdresseResponse> definirParDefaut(@PathVariable String id) {
        return AppelantGeo.identifiant().flatMap(auth -> adresseService.definirParDefaut(auth, id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une de mes adresses")
    public Mono<Void> supprimer(@PathVariable String id) {
        return AppelantGeo.identifiant().flatMap(auth -> adresseService.supprimer(auth, id));
    }
}
