package com.restart.user_service.service;

import com.restart.user_service.dto.request.UserCreationDTO;
import com.restart.user_service.dto.request.UserUpdateDTO;
import com.restart.user_service.dto.response.UserDetailDTO;
import com.restart.user_service.dto.response.UserResponseDTO;
import com.restart.user_service.enums.UserStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Service réactif pour la gestion des utilisateurs
 * Toutes les méthodes retournent Mono/Flux pour accès non-bloquant
 */
public interface UserService {
    
    Mono<UserResponseDTO> createUser(UserCreationDTO dto);
    
    Mono<UserDetailDTO> getUserById(UUID id);
    
    Mono<UserDetailDTO> getUserByAuthUserId(String authUserId);

    /**
     * Le profil de l'appelant, créé À LA VOLÉE s'il manque encore.
     *
     * <p>Le profil applicatif naît d'un événement Kafka {@code user.created}
     * publié par auth-service. À l'inscription, le tout premier {@code GET
     * /users/me} peut DEVANCER cet événement : il rendait alors 404. Cette
     * méthode ferme la course en provisionnant un profil minimal au besoin, puis
     * en le relisant. Réservée au chemin SELF (l'appelant lit le sien) ;
     * {@code getUserByAuthUserId} reste strict pour les appels internes et le
     * listener, qui NE doivent pas créer à la lecture.
     */
    Mono<UserDetailDTO> getOrCreateMyProfile(String authUserId);
    
    // Note: getUserByEmail et getUserByPhone retirés car email/phone sont dans auth-service
    // Pour rechercher par email/phone, utiliser auth-service puis getUserByAuthUserId
    
    Mono<UserDetailDTO> updateUser(UUID id, UserUpdateDTO dto);
    
    Mono<Void> deleteUser(UUID id);
    
    Flux<UserDetailDTO> searchUsers(String query, int limit, int offset);
    
    Flux<UserDetailDTO> getUsersByStatus(UserStatus status, int limit, int offset);
    
    // Note: getUsersByRole retiré car role est dans auth-service
    
    Flux<UserDetailDTO> getAllUsers(int limit, int offset);
}
