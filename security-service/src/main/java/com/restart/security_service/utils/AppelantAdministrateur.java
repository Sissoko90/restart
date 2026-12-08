package com.restart.security_service.utils;

import com.restart.security_service.constant.SecurityConstants;
import com.restart.security_service.exception.SecurityPolicyException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;

/**
 * Identifiant de l'administrateur appelant, lu la ou il a ete etabli.
 *
 * <h2>Pourquoi l'auteur ne vient jamais du corps de la requete</h2>
 *
 * Chaque decision de ce service porte son auteur en base : qui a change un
 * seuil, qui a bloque une adresse, qui a coupe un service. Si cet auteur venait
 * du corps, n'importe quel administrateur pourrait signer ses actes du nom d'un
 * autre — et le journal d'audit, qui est la raison d'etre de ces colonnes,
 * deviendrait une source de desinformation plutot qu'une preuve.
 *
 * <p>Il vient donc du jeton, pose par {@code JwtAuthenticationWebFilter}.
 *
 * <h2>Identifiant qui fait foi vs libelle lisible</h2>
 *
 * L'auteur PERSISTE est toujours le sujet du jeton — un UUID stable, unique,
 * non reattribue, non modifiable. C'est lui qui fait foi : un claim d'affichage
 * (email, nom) peut changer dans le temps, et le prendre comme auteur
 * affaiblirait la non-repudiation du journal.
 *
 * <p>Pour l'affichage, {@link #acteur()} rend EN PLUS un libelle lisible
 * (email/nom), pose en {@code details} par le filtre. Il ACCOMPAGNE l'UUID dans
 * une colonne distincte, il ne le remplace jamais.
 */
public final class AppelantAdministrateur {

    private AppelantAdministrateur() {
    }

    /**
     * @return l'identifiant STABLE de l'administrateur (le sujet du jeton, un
     *         UUID), ou une erreur si le contexte est vide. Ce chemin est
     *         derriere une regle d'autorisation : un contexte vide signale une
     *         regle manquante, pas un appel anonyme legitime.
     */
    public static Mono<String> identifiant() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(Authentication::getName)
                .filter(nom -> nom != null && !nom.isBlank())
                .switchIfEmpty(Mono.error(new SecurityPolicyException(
                        SecurityConstants.APPELANT_NON_IDENTIFIE)));
    }

    /**
     * L'acteur complet : l'identifiant stable (UUID, qui fait foi) ET un libelle
     * lisible (email/nom) pour l'affichage. A utiliser la ou une colonne d'audit
     * veut aussi un nom lisible a cote de l'UUID.
     */
    public static Mono<Acteur> acteur() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .map(authentication -> new Acteur(authentication.getName(), libelle(authentication)))
                .filter(acteur -> acteur.id() != null && !acteur.id().isBlank())
                .switchIfEmpty(Mono.error(new SecurityPolicyException(
                        SecurityConstants.APPELANT_NON_IDENTIFIE)));
    }

    /** Le libelle lisible pose par le filtre ({@code details}), sinon l'UUID. */
    private static String libelle(Authentication authentication) {
        Object details = authentication.getDetails();
        if (details instanceof String libelle && !libelle.isBlank()) {
            return libelle;
        }
        return authentication.getName();
    }
}
