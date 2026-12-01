package com.abdatytch.auth_service.scheduled;

import com.abdatytch.auth_service.repository.UserRepository;
import com.abdatytch.auth_service.repository.UserRoleAssignmentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Suppression automatique des comptes dont l'INVITATION a expiré sans avoir été
 * honorée.
 *
 * <h2>La règle</h2>
 *
 * « quand on creer un utilisateur et lui envoyé un lien pour changer le mot de
 * passe si le delai de token expire que sans que l'utilisateur n'effectue qu'il
 * soit automatiquent supprimer ».
 *
 * <p>Un compte provisionné en mode invitation porte un marqueur
 * {@code invitation_expires_at} = instant d'expiration du lien de définition de
 * mot de passe. Si la personne définit son mot de passe à temps, le marqueur est
 * remis à {@code null} et le compte devient permanent. Sinon, ce balayage le
 * supprime.
 *
 * <h2>Pourquoi ce balayage ne peut PAS supprimer un compte normal</h2>
 *
 * La sélection ({@code UserRepository.trouverInvitationsExpirees}) exige
 * {@code invitation_expires_at IS NOT NULL AND invitation_expires_at < now}. Un
 * compte normal, un {@code SUPER_ADMIN} du seeder, une invitation déjà honorée
 * portent tous {@code invitation_expires_at = NULL} : ils sont hors de portée
 * PAR CONSTRUCTION. Aucune suppression large n'est jamais émise — on sélectionne
 * d'abord les seules invitations échues, puis on supprime par identifiant.
 *
 * <h2>Ordre de suppression</h2>
 *
 * Les affectations de rôles ({@code user_role_assignments}, FK {@code user_id})
 * sont supprimées AVANT l'utilisateur, pour ne pas laisser de lignes orphelines.
 *
 * <h2>Réactif, souscrit explicitement</h2>
 *
 * Une méthode {@code @Scheduled void} n'est pas un point de souscription : la
 * chaîne réactive doit être {@code .subscribe()}e, sinon rien ne s'exécute —
 * exactement le défaut qu'avaient les purges de {@code ScheduledTasksConfig}.
 * {@code @EnableScheduling} est déjà porté par cette même classe de
 * configuration ; aucune activation supplémentaire n'est requise ici.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NettoyageInvitationsExpirees {

    private final UserRepository userRepository;
    private final UserRoleAssignmentRepository roleAssignmentRepository;

    /**
     * Intervalle entre deux balayages, en millisecondes. Défaut 15 min
     * (900000 ms). {@code fixedDelay} : le délai court APRÈS la fin du balayage
     * précédent, jamais de chevauchement.
     */
    @Scheduled(fixedDelayString = "${compte.invitation.nettoyage-intervalle-ms:900000}")
    public void nettoyer() {
        LocalDateTime maintenant = LocalDateTime.now();

        userRepository.trouverInvitationsExpirees(maintenant)
                // concatMap : les suppressions sont sérialisées, une à la fois,
                // ce qui garde un journal lisible et borne la charge sur la base.
                .concatMap(utilisateur -> roleAssignmentRepository
                        .supprimerParUserId(utilisateur.getId())
                        // PUIS l'utilisateur, une fois ses rôles retirés.
                        .then(userRepository.delete(utilisateur))
                        .doOnSuccess(ignore -> log.info(
                                "Invitation expirée supprimée automatiquement : userId={}",
                                utilisateur.getId()))
                        .thenReturn(utilisateur.getId()))
                .count()
                .doOnSuccess(total -> {
                    if (total > 0) {
                        log.info("Nettoyage des invitations expirées terminé : {} compte(s) supprimé(s)",
                                total);
                    }
                })
                .doOnError(erreur -> log.error(
                        "Nettoyage des invitations expirées échoué : {}", erreur.getMessage()))
                // L'échec est signalé sans interrompre l'ordonnanceur : le
                // prochain balayage réessaiera.
                .onErrorComplete()
                .subscribe();
    }
}
