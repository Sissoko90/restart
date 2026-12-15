package com.restart.setting_service.web;

import com.restart.setting_service.constant.SettingsConstants;
import com.restart.setting_service.dto.request.UpdateSettingRequest;
import com.restart.setting_service.dto.response.SettingResponse;
import com.restart.setting_service.service.ISettingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

/**
 * Écriture des paramètres système. Réservé au rôle ADMIN.
 *
 * <p>Chaque modification est tracée avec son auteur : ces paramètres pilotent le
 * comportement de toute la plateforme (mode maintenance, ouverture des inscriptions,
 * politique de mot de passe).
 */
@RestController
@RequestMapping(SettingsConstants.ADMIN_BASE_PATH)
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Settings Admin", description = "Modification des paramètres système")
public class AdminSettingController {

    private final ISettingService settingService;
    private final com.restart.setting_service.service.IBanniereService banniereService;
    private final com.restart.setting_service.service.IAfficheService afficheService;
    private final com.restart.setting_service.service.IThemeService themeService;
    private final com.restart.setting_service.service.IHeroImageService heroImageService;
    private final com.restart.setting_service.service.IEvenementService evenementService;

    // ------------------------------------------------------------- thèmes

    @GetMapping("/themes")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Configurations des thèmes/événements")
    public reactor.core.publisher.Flux<com.restart.setting_service.dto.response.ThemeConfigResponse> themes() {
        return themeService.listerThemes();
    }

    @PutMapping("/themes/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Activer/configurer un thème (upsert)")
    public Mono<com.restart.setting_service.dto.response.ThemeConfigResponse> configurerTheme(
            @PathVariable String id,
            @Valid @RequestBody com.restart.setting_service.dto.request.ThemeConfigRequest demande) {
        return themeService.configurerTheme(id, demande);
    }

    // --------------------------------------------------------------- bannières

    @GetMapping("/bannieres")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Toutes les bannières (gestion)")
    public reactor.core.publisher.Flux<com.restart.setting_service.dto.response.BanniereResponse> bannieres() {
        return banniereService.toutes();
    }

    @PostMapping("/bannieres")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Operation(summary = "Créer une bannière")
    public Mono<com.restart.setting_service.dto.response.BanniereResponse> creerBanniere(
            @Valid @RequestBody com.restart.setting_service.dto.request.BanniereRequest demande) {
        return banniereService.creer(demande);
    }

    @PutMapping("/bannieres/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier une bannière")
    public Mono<com.restart.setting_service.dto.response.BanniereResponse> modifierBanniere(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody com.restart.setting_service.dto.request.BanniereRequest demande) {
        return banniereService.modifier(id, demande);
    }

    @DeleteMapping("/bannieres/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une bannière")
    public Mono<Void> supprimerBanniere(@PathVariable java.util.UUID id) {
        return banniereService.supprimer(id);
    }

    // --------------------------------------------------------------- affiches

    @GetMapping("/affiches")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Toutes les affiches (gestion)")
    public reactor.core.publisher.Flux<com.restart.setting_service.dto.response.AfficheResponse> affiches() {
        return afficheService.toutes();
    }

    @PostMapping("/affiches")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Operation(summary = "Créer une affiche")
    public Mono<com.restart.setting_service.dto.response.AfficheResponse> creerAffiche(
            @Valid @RequestBody com.restart.setting_service.dto.request.AfficheRequest demande) {
        return afficheService.creer(demande);
    }

    @PutMapping("/affiches/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier une affiche")
    public Mono<com.restart.setting_service.dto.response.AfficheResponse> modifierAffiche(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody com.restart.setting_service.dto.request.AfficheRequest demande) {
        return afficheService.modifier(id, demande);
    }

    @DeleteMapping("/affiches/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une affiche")
    public Mono<Void> supprimerAffiche(@PathVariable java.util.UUID id) {
        return afficheService.supprimer(id);
    }

    // ----------------------------------------------------- images du hero

    @GetMapping("/hero-images")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Toutes les images du hero (gestion)")
    public reactor.core.publisher.Flux<com.restart.setting_service.dto.response.HeroImageResponse> heroImages() {
        return heroImageService.toutes();
    }

    @PostMapping("/hero-images")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Operation(summary = "Ajouter une image de hero")
    public Mono<com.restart.setting_service.dto.response.HeroImageResponse> creerHeroImage(
            @Valid @RequestBody com.restart.setting_service.dto.request.HeroImageRequest demande) {
        return heroImageService.creer(demande);
    }

    @PutMapping("/hero-images/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier une image de hero")
    public Mono<com.restart.setting_service.dto.response.HeroImageResponse> modifierHeroImage(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody com.restart.setting_service.dto.request.HeroImageRequest demande) {
        return heroImageService.modifier(id, demande);
    }

    @DeleteMapping("/hero-images/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer une image de hero")
    public Mono<Void> supprimerHeroImage(@PathVariable java.util.UUID id) {
        return heroImageService.supprimer(id);
    }

    // ------------------------------------------------------- événements

    @GetMapping("/events")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Tous les evenements (gestion)")
    public reactor.core.publisher.Flux<com.restart.setting_service.dto.response.EvenementResponse> events() {
        return evenementService.toutes();
    }

    @GetMapping("/events/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Un evenement et TOUTES ses journees (pour l'edition)")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> evenement(
            @org.springframework.web.bind.annotation.PathVariable java.util.UUID id) {
        return evenementService.parId(id);
    }

    @PostMapping("/events")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    @Operation(summary = "Creer un evenement")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> creerEvenement(
            @Valid @RequestBody com.restart.setting_service.dto.request.CreationEvenementRequest demande) {
        return evenementService.creer(demande);
    }

    @PutMapping("/events/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier un evenement (le slug ne change pas)")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> modifierEvenement(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody com.restart.setting_service.dto.request.MajEvenementRequest demande) {
        return evenementService.modifier(id, demande);
    }

    @DeleteMapping("/events/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer un evenement (cascade sur les journees)")
    public Mono<Void> supprimerEvenement(@PathVariable java.util.UUID id) {
        return evenementService.supprimer(id);
    }

    @PutMapping("/events/{id}/actif/{actif}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Activer/desactiver un evenement")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> definirActifEvenement(
            @PathVariable java.util.UUID id, @PathVariable boolean actif) {
        return evenementService.definirActif(id, actif);
    }

    @PutMapping("/events/{id}/journees")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Remplacer le calendrier d'un evenement",
            description = "Remplacement COMPLET : efface les journees existantes puis "
                    + "insere celles fournies ; renvoie l'evenement avec ses journees.")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> remplacerJournees(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody com.restart.setting_service.dto.request.JourneesRequest demande) {
        return evenementService.remplacerJournees(id, demande);
    }

    @PutMapping("/system/{key}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Modifier un paramètre système",
            description = "La valeur est validée contre le type déclaré. Clé hors catalogue : 404.")
    public Mono<SettingResponse> updateSystemSetting(
            @PathVariable String key,
            @Valid @RequestBody UpdateSettingRequest request,
            @AuthenticationPrincipal String adminId) {
        return settingService.updateSystemSetting(key, request.getValue(),
                adminId != null ? adminId : "unknown");
    }

    @DeleteMapping("/system/{key}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Réinitialiser un paramètre système",
            description = "Supprime la surcharge : le paramètre reprend sa valeur de configuration")
    public Mono<SettingResponse> resetSystemSetting(@PathVariable String key) {
        return settingService.resetSystemSetting(key);
    }

    @DeleteMapping("/users/{userId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @Operation(summary = "Supprimer toutes les préférences d'un utilisateur",
            description = "Utilisé lors de la suppression d'un compte")
    public Mono<ResponseEntity<Void>> deleteAllUserSettings(@PathVariable String userId) {
        return settingService.deleteAllUserSettings(userId)
                .thenReturn(ResponseEntity.noContent().<Void>build());
    }
}
