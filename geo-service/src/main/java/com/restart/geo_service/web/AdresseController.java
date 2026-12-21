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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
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
}
