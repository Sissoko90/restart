package com.restart.auth_service.service;

import com.restart.auth_service.dto.request.CreateUserWithRolesRequest;
import com.restart.auth_service.dto.request.ReinitialiserMotDePasseRequest;
import com.restart.auth_service.dto.response.ReinitialisationMotDePasseResponse;
import com.restart.auth_service.dto.response.UserWithRolesResponse;
import com.restart.auth_service.enums.UserRole;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Interface pour la gestion des utilisateurs avec rôles multiples
 */
public interface IUserRoleManagementService {
    
    /**
     * Crée un utilisateur avec plusieurs rôles
     */
    Mono<UserWithRolesResponse> createUserWithRoles(CreateUserWithRolesRequest request);
    
    /**
     * Ajoute un rôle à un utilisateur existant
     */
    Mono<UserWithRolesResponse> addRoleToUser(String userId, UserRole role);
    
    /**
     * Supprime un rôle d'un utilisateur
     */
    Mono<UserWithRolesResponse> removeRoleFromUser(String userId, UserRole role);
    
    /**
     * Récupère un utilisateur avec tous ses rôles
     */
    Mono<UserWithRolesResponse> getUserWithRoles(String userId);
    
    /**
     * Récupère tous les utilisateurs ayant un rôle spécifique
     */
    Flux<UserWithRolesResponse> getUsersByRole(UserRole role);

    /**
     * Recherche administrative de comptes par identité, avec filtre de rôle
     * optionnel.
     *
     * <p>Le terme est comparé au courriel, au numéro, au prénom, au nom et au
     * nom complet ({@code prénom + nom}). Un terme vide retourne les comptes les
     * plus récemment connectés : l'écran d'administration affiche ainsi une
     * première page sans exiger de frappe.
     *
     * @param terme terme libre, éventuellement vide
     * @param role  rôle à exiger, ou {@code null} pour ne pas filtrer
     */
    Flux<UserWithRolesResponse> rechercherComptes(String terme, UserRole role);
    
    /**
     * Change le rôle principal d'un utilisateur
     */
    Mono<UserWithRolesResponse> changePrimaryRole(String userId, UserRole newPrimaryRole);

    /**
     * Réinitialise le mot de passe d'un utilisateur, à l'initiative d'un
     * administrateur. Deux modes (voir {@link ReinitialiserMotDePasseRequest}) :
     * mot de passe temporaire LISIBLE généré, ou mot de passe imposé par l'admin.
     * Le nouveau mot de passe est livré sur le canal choisi (jamais renvoyé en
     * clair dans la réponse), et le compte est déverrouillé pour qu'il fonctionne
     * aussitôt. Refusé sur un {@code SUPER_ADMIN}.
     */
    Mono<ReinitialisationMotDePasseResponse> reinitialiserMotDePasse(
            String userId, ReinitialiserMotDePasseRequest request);

    /**
     * Re-provisionne les profils applicatifs manquants côté user-service.
     *
     * <p>Republie {@code user.created} pour chaque compte « réel » (hors
     * invitation non honorée). user-service recrée le profil manquant de façon
     * idempotente ({@code existsByAuthUserId}) : un profil déjà présent n'est pas
     * dupliqué. Correctif ponctuel pour les comptes créés avant que la création
     * administrative n'émette l'événement, ou pendant une indisponibilité de
     * user-service.
     *
     * @return le nombre d'événements republiés
     */
    Mono<Long> reprovisionnerProfils();

    /**
     * Force le changement de mot de passe pour TOUS les comptes et révoque
     * toutes les sessions actives — la réponse à une fuite de base. Réservé au
     * SUPER_ADMIN (gardé par chemin), qui en est lui-même exempté. Rend le
     * nombre de comptes forcés.
     */
    Mono<Long> forcerChangementMotDePassePourTous();
}
