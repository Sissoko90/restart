package com.restart.user_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.user_service.entities.User;
import com.restart.user_service.entities.UserProfile;
import com.restart.user_service.repository.UserProfileRepository;
import com.restart.user_service.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les données personnelles détenues par user-service pour l'export.
 *
 * <p>Pendant de {@code ProfileErasureService} : là où l'effacement vide ces
 * champs, l'export les restitue. Deux emplacements — la ligne {@code users}
 * (date de naissance, photo, statut) et la ligne {@code user_profiles}
 * (biographie, adresse, ville, pays, code postal, préférences).
 *
 * <p>Un objet vide (et non une erreur) quand user-service ne détient rien sur ce
 * porteur : l'orchestrateur le lira comme une part VIDE, réponse valide.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UserExportService {

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String authUserId) {
        return userRepository.findByAuthUserId(authUserId)
                .flatMap(user -> profileRepository.findByUserId(user.getId())
                        .map(profil -> (JsonNode) composer(user, profil))
                        .defaultIfEmpty(composer(user, null)))
                .defaultIfEmpty(mapper.createObjectNode())
                .doOnSuccess(n -> log.debug("Export user-service composé pour {}", authUserId));
    }

    private ObjectNode composer(User user, UserProfile profil) {
        ObjectNode n = mapper.createObjectNode();
        n.put("dateDeNaissance",
                user.getDateOfBirth() == null ? null : user.getDateOfBirth().toString());
        n.put("photoDeProfil", user.getProfilePictureUrl());
        n.put("statut", user.getStatus() == null ? null : user.getStatus().name());

        if (profil != null) {
            n.put("bio", profil.getBio());
            n.put("adresse", profil.getAddress());
            n.put("ville", profil.getCity());
            n.put("pays", profil.getCountry());
            n.put("codePostal", profil.getPostalCode());
            ObjectNode prefs = n.putObject("preferences");
            if (profil.getPreferences() != null) {
                profil.getPreferences().forEach(prefs::put);
            }
        }
        return n;
    }
}
