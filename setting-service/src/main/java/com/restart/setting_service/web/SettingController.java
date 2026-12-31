package com.restart.setting_service.web;

import com.restart.commons.consent.ConsentementDeFinalite;
import com.restart.commons.security.ResourceOwnershipGuard;
import com.restart.setting_service.exception.SettingNotFoundException;
import com.restart.setting_service.constant.SettingsConstants;
import com.restart.setting_service.dto.request.UpdateSettingRequest;
import com.restart.setting_service.dto.response.SettingResponse;
import com.restart.setting_service.dto.response.UserSettingResponse;
import com.restart.setting_service.enums.SettingCategory;
import com.restart.setting_service.service.ISettingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Lecture des paramètres système et gestion des préférences utilisateur.
 *
 * <p>Exposé sous {@code /settings/**} ; le Gateway y route {@code /api/v1/settings/**}.
 * L'écriture des paramètres <b>système</b> est réservée aux administrateurs et vit
 * dans {@link AdminSettingController}.
 */
@RestController
@RequestMapping(SettingsConstants.BASE_PATH)
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Settings", description = "Paramètres système (lecture) et préférences utilisateur")
public class SettingController {

    private final ISettingService settingService;
    private final com.restart.setting_service.service.IBanniereService banniereService;
    private final com.restart.setting_service.service.IAfficheService afficheService;
    private final com.restart.setting_service.service.IThemeService themeService;
    private final com.restart.setting_service.service.IHeroImageService heroImageService;
    private final com.restart.setting_service.service.IEvenementService evenementService;

    @GetMapping("/theme-actif")
    @Operation(summary = "Le thème/événement actif",
            description = "Endpoint PUBLIC : le thème saisonnier en cours (ou 204 si aucun). "
                    + "Le site l'applique (accent, décor, hero festif).")
    public Mono<ResponseEntity<com.restart.setting_service.dto.response.ThemeActifResponse>> themeActif() {
        return themeService.themeActif()
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.noContent().build());
    }

    @GetMapping("/bannieres")
    @Operation(summary = "Les bannières à afficher",
            description = "Endpoint PUBLIC : les bannières actives et dans leur fenêtre, "
                    + "triées ; le site les fait tourner une à une.")
    public Flux<com.restart.setting_service.dto.response.BanniereResponse> getBannieres() {
        return banniereService.aAfficher();
    }

    @GetMapping("/affiches")
    @Operation(summary = "Les affiches de l'accueil",
            description = "Endpoint PUBLIC : les affiches actives et dans leur fenêtre, triées ; "
                    + "le carrousel d'accueil les fait défiler.")
    public Flux<com.restart.setting_service.dto.response.AfficheResponse> getAffiches() {
        return afficheService.aAfficher();
    }

    @GetMapping("/hero-images")
    @Operation(summary = "Les images du hero par défaut",
            description = "Endpoint PUBLIC : les images actives du hero d'accueil (hors "
                    + "événement), triées ; le site les fait tourner.")
    public Flux<com.restart.setting_service.dto.response.HeroImageResponse> getHeroImages() {
        return heroImageService.actives();
    }

    @GetMapping("/events")
    @Operation(summary = "Les evenements commerciaux",
            description = "Endpoint PUBLIC : les evenements actifs, tries (sans leurs "
                    + "journees) ; le detail d'un evenement se lit par son slug.")
    public Flux<com.restart.setting_service.dto.response.EvenementResponse> getEvents() {
        return evenementService.actifs();
    }

    @GetMapping("/events/{slug}")
    @Operation(summary = "Le detail d'un evenement (calendrier)",
            description = "Endpoint PUBLIC : l'evenement et ses journees actives, "
                    + "triees et images signees. 404 si le slug est inconnu ou inactif.")
    public Mono<com.restart.setting_service.dto.response.EvenementResponse> getEvent(
            @PathVariable String slug) {
        return evenementService.parSlug(slug);
    }

    @GetMapping("/system")
    @Operation(summary = "Tous les paramètres système",
            description = "Valeur courante, valeur par défaut et indicateur de surcharge")
    public Flux<SettingResponse> getSystemSettings(
            @RequestParam(required = false) SettingCategory category) {
        return (category != null
                ? settingService.getSystemSettingsByCategory(category)
                : settingService.getAllSystemSettings())
                .map(SettingController::sansAuteur);
    }

    @GetMapping("/system/{key}")
    @Operation(summary = "Un paramètre système")
    public Mono<SettingResponse> getSystemSetting(@PathVariable String key) {
        return settingService.getSystemSetting(key).map(SettingController::sansAuteur);
    }

    /**
     * Retire l'auteur de la derniere modification d'un parametre systeme.
     *
     * <p>{@code /settings/system} n'exige qu'une authentification : tout
     * utilisateur le lit. {@code updatedBy} y exposait l'UUID de l'administrateur
     * ayant modifie le parametre (pentest 2026-12-31) — une donnee d'exploitation
     * qui n'a aucun interet pour un lecteur ordinaire et designe un compte
     * privilegie. L'administrateur, lui, continue de le voir via les endpoints
     * {@code /admin/settings/**}. On masque donc le seul champ auteur, sans
     * toucher ni au service ni au DTO.
     */
    private static SettingResponse sansAuteur(SettingResponse reponse) {
        reponse.setUpdatedBy(null);
        return reponse;
    }

    @GetMapping("/banniere")
    @Operation(summary = "La bannière promotionnelle globale",
            description = "Endpoint PUBLIC : un visiteur non connecté peut lire la bannière. "
                    + "N'expose QUE la bannière, jamais les autres réglages système.")
    public Mono<com.restart.setting_service.dto.response.BannerResponse> getBanniere() {
        return settingService.getBanniere();
    }

    /**
     * Refus indistinguable d'une ressource absente.
     *
     * <p>Un 403 confirmerait l'existence du porteur : sur une suite
     * d'identifiants, cela permet d'enumerer les comptes sans lire une seule
     * preference.
     */
    private Throwable refus(String userId) {
        return new SettingNotFoundException("Aucune preference pour " + userId);
    }

    @GetMapping("/users/{userId}")
    @Operation(summary = "Préférences d'un utilisateur")
    public Flux<UserSettingResponse> getUserSettings(@PathVariable String userId) {
        // L'identifiant vient du chemin. Sans verification, tout porteur d'un
        // jeton valide lisait les preferences de n'importe qui — et leur valeur
        // est une chaine libre, qui peut contenir n'importe quelle donnee
        // personnelle (voir docs/COMPLIANCE.md).
        return ResourceOwnershipGuard.guardMany(userId, refus(userId),
                settingService.getUserSettings(userId));
    }

    @GetMapping("/users/{userId}/{key}")
    @Operation(summary = "Une préférence utilisateur",
            description = "404 si l'utilisateur n'a pas défini cette préférence")
    public Mono<ResponseEntity<UserSettingResponse>> getUserSetting(
            @PathVariable String userId, @PathVariable String key) {
        return ResourceOwnershipGuard.guard(userId, refus(userId),
                settingService.getUserSetting(userId, key)
                        .map(ResponseEntity::ok)
                        .defaultIfEmpty(ResponseEntity.notFound().build()));
    }

    @PutMapping("/users/{userId}/{key}")
    @Operation(summary = "Définir une préférence utilisateur")
    public Mono<UserSettingResponse> updateUserSetting(
            @PathVariable String userId,
            @PathVariable String key,
            @Valid @RequestBody UpdateSettingRequest request) {
        // Modifier les preferences d'autrui : la meme faille, en ecriture.
        return ResourceOwnershipGuard.guard(userId, refus(userId),
                settingService.updateUserSetting(userId, key, request.getValue()));
    }

    @DeleteMapping("/users/{userId}/{key}")
    @Operation(summary = "Supprimer une préférence utilisateur")
    public Mono<ResponseEntity<Void>> deleteUserSetting(
            @PathVariable String userId, @PathVariable String key) {
        return ResourceOwnershipGuard.guard(userId, refus(userId),
                settingService.deleteUserSetting(userId, key)
                        .thenReturn(ResponseEntity.noContent().<Void>build()));
    }

    /**
     * Confort en lecture : les consentements par finalité d'une personne, projetés
     * depuis les clés {@code consentement.finalite.*} de son magasin.
     *
     * <p>Rend une carte {@code finalite -> true|false|null} pour les quatre
     * finalités connues ({@link ConsentementDeFinalite.Finalite}). {@code null}
     * signifie que la personne ne s'est pas prononcée (c'est le lecteur — le
     * service d'analytics/reco — qui applique alors sa politique, refus par
     * défaut). L'ÉCRITURE ne passe PAS par ici : elle réutilise
     * {@code PUT /settings/users/{userId}/{key}} avec la clé
     * {@code consentement.finalite.<x>}. Même garde de propriété que le reste.
     */
    @GetMapping("/users/{userId}/consentements")
    @Operation(summary = "Consentements par finalité d'un utilisateur",
            description = "Projette les clés consentement.finalite.* en {finalite: true|false|null}. "
                    + "null = la personne ne s'est pas prononcée. L'écriture passe par PUT .../{key}.")
    public Mono<Map<String, Boolean>> getUserConsents(@PathVariable String userId) {
        return ResourceOwnershipGuard.guard(userId, refus(userId),
                settingService.getUserSettings(userId)
                        .filter(s -> s.getValue() != null)
                        .collectMap(UserSettingResponse::getKey, UserSettingResponse::getValue)
                        .map(prefs -> {
                            Map<String, Boolean> consentements = new LinkedHashMap<>();
                            for (ConsentementDeFinalite.Finalite f : ConsentementDeFinalite.Finalite.values()) {
                                consentements.put(f.name().toLowerCase(Locale.ROOT),
                                        ConsentementDeFinalite.lire(prefs, f));
                            }
                            return consentements;
                        }));
    }
}
