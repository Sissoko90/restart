package com.restart.auth_service.repository;

import com.restart.auth_service.entities.User;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;

@Repository
public interface UserRepository extends ReactiveCrudRepository<User, String> {

    Mono<User> findByPhoneNumber(String phoneNumber);

    Mono<User> findByEmail(String email);

    /**
     * Force le changement de mot de passe pour TOUS les comptes (réponse à une
     * fuite de base), <b>sauf les SUPER_ADMIN</b> : l'autorité de secours doit
     * rester utilisable (elle est déjà protégée par un 2FA non négociable), et
     * la verrouiller dans un parcours de changement couperait le moyen de gérer
     * l'incident. Rend le nombre de lignes affectées.
     */
    @Modifying
    @Query("UPDATE users SET must_change_password = true "
            + "WHERE role <> 'SUPER_ADMIN' AND must_change_password = false")
    Mono<Long> forcerChangementMotDePassePourTous();

    Mono<Boolean> existsByPhoneNumber(String phoneNumber);

    Mono<Boolean> existsByEmail(String email);

    /**
     * Recherche administrative de comptes par identité.
     *
     * <p>Cette table est la <b>source de vérité</b> de l'identité : courriel,
     * numéro, prénom et nom vivent ici, et nulle part ailleurs. user-service ne
     * garde que {@code auth_user_id} et le profil applicatif (ville, pays,
     * adresse). Une recherche d'administration par nom / courriel / téléphone ne
     * peut donc aboutir que depuis ce dépôt — c'est pourquoi l'écran « Gestion
     * des comptes » interroge auth-service et non user-service.
     *
     * <p>{@code ILIKE} pour ignorer la casse. Le motif est déjà encadré de
     * {@code %} par l'appelant. La concaténation {@code prénom + ' ' + nom}
     * permet de retrouver « Makan Sissoko » d'une seule frappe, ce qu'aucune
     * colonne seule ne couvre. {@code COALESCE} évite qu'un nom partiellement
     * nul annule toute la ligne : {@code NULL || '…'} vaut {@code NULL} en SQL,
     * et la ligne disparaîtrait en silence.
     *
     * <p>Aucun filtre de rôle ici : le rôle est porté par les affectations
     * ({@code user_roles}) et par la colonne {@code role}, filtrés en aval par
     * le service, qui connaît déjà la logique des rôles multiples.
     *
     * @param motif motif {@code ILIKE} déjà encadré de {@code %}
     */
    @Query("SELECT * FROM users WHERE "
            + "email ILIKE :motif "
            + "OR phone_number ILIKE :motif "
            + "OR first_name ILIKE :motif "
            + "OR last_name ILIKE :motif "
            + "OR (COALESCE(first_name, '') || ' ' || COALESCE(last_name, '')) ILIKE :motif "
            + "ORDER BY last_login DESC NULLS LAST "
            + "LIMIT :limit OFFSET :offset")
    Flux<User> rechercherParIdentite(String motif, int limit, int offset);

    /**
     * Les invitations EN ATTENTE dont l'échéance est dépassée — et <b>rien
     * d'autre</b>.
     *
     * <h3>Requête de sélection SÛRE</h3>
     *
     * La condition {@code invitation_expires_at IS NOT NULL} est la garde : un
     * compte normal, un {@code SUPER_ADMIN} du seeder, une invitation déjà
     * honorée portent tous {@code invitation_expires_at = NULL} et sont donc
     * exclus PAR CONSTRUCTION — jamais une sélection large de la table. La
     * seconde condition restreint encore aux seules invitations échues. Le
     * planificateur sélectionne d'abord, puis supprime par identifiant, pour
     * pouvoir retirer les affectations de rôles AVANT l'utilisateur et
     * journaliser chaque suppression.
     *
     * @param maintenant l'instant de référence ; une invitation est échue si
     *                   son échéance lui est antérieure
     */
    @Query("SELECT * FROM users "
            + "WHERE invitation_expires_at IS NOT NULL "
            + "AND invitation_expires_at < :maintenant")
    Flux<User> trouverInvitationsExpirees(LocalDateTime maintenant);
}
