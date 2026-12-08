package com.abdatytch.auth_service.dto.request;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Second facteur d'une connexion sociale (#1).
 *
 * <p>Un seul DTO pour les deux étapes :
 * <ul>
 *   <li>{@code /oauth2/2fa/send} lit {@code methode} ({@code sms} ou
 *       {@code email}) et envoie un code — TOTP n'en a pas besoin ;</li>
 *   <li>{@code /oauth2/2fa/verify} lit {@code code} (TOTP, code de secours, ou
 *       code reçu par SMS/courriel).</li>
 * </ul>
 *
 * <p>Le compte n'est JAMAIS désigné ici : il vient du {@code tempToken} présenté
 * en {@code Authorization: Bearer}, validé par la chaîne de sécurité.
 *
 * <p>La validation reste volontairement souple : le {@code code} peut être un
 * TOTP à six chiffres OU un code de secours à dix caractères alphanumériques —
 * le motif strict de {@code CodeRequest} rejetterait le second. La vérification
 * fine appartient au service, qui sait quelle méthode le compte a activée.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OAuth2DeuxFacteursRequest {

    @Size(max = 10, message = "Méthode invalide")
    private String methode;

    @Size(max = 20, message = "Code invalide")
    private String code;
}
