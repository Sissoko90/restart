package com.abdatytch.auth_service.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * État du second facteur d'un compte, pour l'écran de réglages.
 *
 * <p>Pour chaque méthode : est-elle <b>active</b> (le compte l'a allumée) et est-elle
 * <b>disponible</b> (activable) ? SMS exige le téléphone vérifié, e-mail l'adresse
 * vérifiée ; TOTP est toujours disponible (il s'enrôle). L'écran n'affiche le choix
 * qu'à la connexion si au moins une méthode est active, et ne montre que les actives.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EtatDeuxFacteurs {

    private boolean totpActif;
    private boolean smsActif;
    private boolean emailActif;

    /** Le téléphone est-il vérifié (donc SMS 2FA activable) ? */
    private boolean smsDisponible;

    /** L'adresse est-elle vérifiée (donc e-mail 2FA activable) ? */
    private boolean emailDisponible;
}
