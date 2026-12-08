package com.abdatytch.auth_service.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AuthResponse {
    
    private String accessToken;
    private String refreshToken;
    private String tokenType;
    private Long expiresIn;
    private UserResponse user;

    /**
     * Vrai quand le mot de passe est bon mais qu'un second facteur reste à
     * fournir. Les jetons sont alors {@code null} ; {@code availableMethods}
     * liste les méthodes 2FA activées par le compte, parmi lesquelles le client
     * choisit (TOTP en ligne, ou SMS/e-mail via leurs endpoints auth-verify).
     */
    private Boolean twoFactorRequired;

    /** Méthodes 2FA activées (ex. {@code ["sms","totp"]}). Null hors 2FA. */
    private java.util.List<String> availableMethods;
}
