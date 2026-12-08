package com.abdatytch.security_service.dto.request;

import com.abdatytch.security_service.constant.SecurityConstants;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Ouverture d'une fenetre de maintenance.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Coupure annoncee, globale ou limitee a un service")
public class OuvertureDeMaintenanceRequest {

    /**
     * Nom du service, ou {@code *} pour toute la plateforme.
     *
     * <p>Le nom tel que Consul le connait — {@code auth-service} — parce que
     * c'est celui que le gateway utilise pour router. Un nom libre obligerait a
     * une table de correspondance, donc a un endroit de plus ou se tromper.
     */
    @NotBlank(message = SecurityConstants.SERVICE_REQUIS)
    @Size(max = 60)
    @Schema(description = "Nom Consul du service, ou « * » pour toute la plateforme",
            example = "auth-service", requiredMode = Schema.RequiredMode.REQUIRED)
    private String service;

    /**
     * Message affiche a l'appelant. Obligatoire.
     *
     * <p>Une maintenance sans message rend un refus que personne ne sait
     * interpreter : le client ne distingue pas une coupure voulue d'une panne,
     * et appelle le support pour le dire.
     */
    @NotBlank(message = SecurityConstants.MESSAGE_MAINTENANCE_REQUIS)
    @Size(max = 500)
    @Schema(description = "Ce que lira l'appelant pendant la coupure",
            example = "Mise a jour en cours, retour prevu a 14h00",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String message;

    @Schema(description = "Debut. Absent = immediat. Dans le futur = annonce sans couper")
    private Instant debuteLe;

    @Schema(description = "Fin annoncee. Absente = coupure sans terme, signalee comme telle")
    private Instant finitLe;

    /**
     * Motif de chemin a couper, ou absent pour couper tout le service.
     *
     * <p>Exprime dans les coordonnees de la documentation OpenAPI du service —
     * {@code /orders/{id}}, {@code /products/**} — et non le chemin public. Le
     * gateway ramene le chemin public sur ce chemin interne avant de rapprocher
     * le motif.
     */
    @Size(max = 200)
    @Pattern(regexp = "^/.*", message = SecurityConstants.CHEMIN_MAINTENANCE_INVALIDE)
    @Schema(description = "Motif de chemin (coordonnees OpenAPI du service), ex. /orders/{id}. "
            + "Absent = service entier",
            example = "/orders/{id}")
    private String chemin;

    /**
     * Methode HTTP ciblee, ou {@code *} pour toutes. Requise si {@link #chemin}
     * est present, absente sinon (voir {@link #isCoherenceCheminMethode()}).
     */
    @Pattern(regexp = "^(GET|POST|PUT|PATCH|DELETE|\\*)$",
            message = SecurityConstants.METHODE_MAINTENANCE_INVALIDE)
    @Schema(description = "Methode HTTP ciblee, ou « * » pour toutes. Requise si chemin present",
            example = "POST")
    private String methode;

    /**
     * Le message ne peut pas contenir le separateur du cache.
     *
     * <p>Le cache serialise {@code message|echeance} en plat, parce que le
     * gateway le lit sur le chemin de chaque requete et qu'un desserialisateur
     * JSON y ajouterait du travail pour deux champs. Un message contenant une
     * barre verticale serait donc decoupe au mauvais endroit, et l'appelant
     * lirait un message tronque avec une echeance absurde.
     *
     * <p>Verifie ici plutot que corrige en silence : alterer le message d'un
     * administrateur sans le lui dire est pire que le refuser.
     */
    @AssertTrue(message = SecurityConstants.MESSAGE_MAINTENANCE_SEPARATEUR_INTERDIT)
    public boolean isMessageSansSeparateur() {
        return message == null || !message.contains(SecurityConstants.SEPARATEUR_MAINTENANCE);
    }

    /**
     * La fin ne peut pas preceder le debut.
     *
     * <p>Une fenetre deja terminee a l'ouverture ne couperait rien, et l'appel
     * rendrait pourtant un succes : l'administrateur croirait la maintenance
     * active.
     */
    @AssertTrue(message = SecurityConstants.FENETRE_DEJA_TERMINEE)
    public boolean isFenetreCoherente() {
        if (debuteLe == null || finitLe == null) {
            return true;
        }
        return finitLe.isAfter(debuteLe);
    }

    /**
     * Le message ne peut pas contenir de caractere de controle.
     *
     * <p>Le cache serialise les regles par chemin avec un marqueur de controle
     * en tete et un saut de ligne entre regles (voir {@code CacheDeMaintenance}).
     * Un message contenant l'un ou l'autre serait decoupe au mauvais endroit, ou
     * se ferait passer pour un marqueur. Refuse ici plutot que corrige en
     * silence : alterer le message d'un administrateur sans le lui dire est pire
     * que le refuser — meme regle que le separateur « | ».
     */
    @AssertTrue(message = SecurityConstants.MESSAGE_MAINTENANCE_CONTROLE_INTERDIT)
    public boolean isMessageSansCaractereDeControle() {
        if (message == null) {
            return true;
        }
        for (int i = 0; i < message.length(); i++) {
            if (message.charAt(i) < 0x20) {
                return false;
            }
        }
        return true;
    }

    /**
     * Chemin et methode vont ensemble, ou pas du tout.
     *
     * <p>Un chemin sans methode ne saurait quelle methode couper ; une methode
     * sans chemin ne designe aucun endpoint. Aucun des deux = coupure de service
     * entier, le comportement historique.
     */
    @AssertTrue(message = SecurityConstants.MAINTENANCE_CHEMIN_METHODE_INCOHERENTS)
    public boolean isCoherenceCheminMethode() {
        boolean aChemin = chemin != null && !chemin.isBlank();
        boolean aMethode = methode != null && !methode.isBlank();
        return aChemin == aMethode;
    }

    /**
     * Un chemin cible un service concret, jamais {@code *}.
     *
     * <p>{@code *} coupe la plateforme entiere ; le restreindre a un chemin
     * n'aurait de sens que compare au chemin de chaque service, ce que le gateway
     * ne fait pas pour la coupure globale (il la lit en premier, avant meme de
     * resoudre le service cible). On garde donc {@code *} = plateforme entiere.
     */
    @AssertTrue(message = SecurityConstants.CHEMIN_PLATEFORME_INTERDIT)
    public boolean isCheminSurServiceConcret() {
        boolean aChemin = chemin != null && !chemin.isBlank();
        boolean surPlateforme = service != null
                && com.abdatytch.commons.security.ClesRedisSecurite
                        .MAINTENANCE_TOUTE_PLATEFORME.equals(service.trim());
        return !(aChemin && surPlateforme);
    }
}
