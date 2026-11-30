package com.abdatytch.auth_service.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Corps de l'action « ce n'est pas moi » : le jeton à usage unique porté par
 * l'alerte (lien du courriel ou action de la notification).
 *
 * <p>Endpoint PUBLIC : la personne peut l'appeler sans être connectée — elle est
 * justement peut-être en train de se faire déposséder. Le jeton EST le secret,
 * et sa seule présentation suffit à déclencher le blocage.
 */
@Data
public class PasMoiRequest {

    @NotBlank(message = "Le jeton est obligatoire")
    private String token;
}
