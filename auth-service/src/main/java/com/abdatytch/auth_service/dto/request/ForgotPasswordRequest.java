package com.abdatytch.auth_service.dto.request;

import com.abdatytch.auth_service.constants.AppConstants;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Demande de réinitialisation : par NUMÉRO ou par ADRESSE, au choix.
 *
 * <p>Ne portait que {@code phoneNumber} et l'exigeait : un compte créé par
 * courriel, sans téléphone vérifié, ne pouvait pas reprendre la main. Ce DTO
 * accepte désormais l'un <b>ou</b> l'autre, exactement comme
 * {@code ResendCodeRequest} et {@code LoginRequest} — la réinitialisation
 * n'invente pas de canal, elle suit celui dont la personne dispose.
 *
 * <p>L'envoi d'un code par courriel existait déjà (inscription/connexion par
 * e-mail) ; seul l'<b>aiguillage</b> de ce parcours manquait. Il vit dans
 * {@code AuthServiceImpl.initiateForgotPassword}, pas ici : choisir le canal
 * est une règle métier.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ForgotPasswordRequest {

    /**
     * Numéro E.164, quand c'est le canal choisi.
     *
     * <p>Pas de {@code @NotBlank} : l'absence est permise puisque l'adresse est
     * l'autre canal. Le motif reste, lui : sans lui, un numéro quelconque
     * partirait jusqu'au service, qui en déduit un indicatif — ce dépôt a déjà
     * corrigé un 500 venu de là. C'est {@link #isUnSeulCanalFourni()} qui exige
     * qu'un des deux soit présent.
     */
    @Pattern(regexp = AppConstants.PHONE_PATTERN, message = AppConstants.PHONE_INVALID_MESSAGE)
    private String phoneNumber;

    @Email(message = AppConstants.EMAIL_INVALID_MESSAGE)
    private String email;

    /**
     * Un canal, et un seul.
     *
     * <p>Les deux renseignés seraient ambigus — on ne saurait où envoyer le
     * code ; aucun des deux ne désigne personne.
     */
    @AssertTrue(message = AppConstants.RESEND_CANAL_UNIQUE_REQUIS)
    public boolean isUnSeulCanalFourni() {
        boolean parTelephone = phoneNumber != null && !phoneNumber.isBlank();
        boolean parAdresse = email != null && !email.isBlank();
        return parTelephone ^ parAdresse;
    }
}
