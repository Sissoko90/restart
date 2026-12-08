package com.abdatytch.auth_service.dto.request;

import lombok.Data;

/**
 * Début d'une authentification biométrique, pour un utilisateur <b>non encore
 * connecté</b>.
 *
 * <h2>Pourquoi cette requête existe</h2>
 *
 * {@code POST /auth/biometric/authenticate/initiate} lisait l'identité par
 * {@code extractUserIdFromToken} : il exigeait donc un jeton. Or la biométrie
 * est une <b>méthode de connexion</b> — pour s'y authentifier, il fallait déjà
 * être authentifié. Le même cercle que {@code /auth/login}, à un second
 * endroit, et il rendait ce parcours inutilisable.
 *
 * <p>L'identifiant remplace donc le jeton. {@code register/**} garde le jeton :
 * on y ajoute un authentificateur à un compte existant, ce qui suppose
 * légitimement une session.
 *
 * <h2>Identifiant OPTIONNEL : les deux flux de connexion</h2>
 *
 * <ul>
 *   <li><b>Avec identifiant</b> (repli) : le serveur résout le compte et range
 *       le défi par utilisateur. Utile quand le navigateur ne gère pas les clés
 *       découvrables, ou quand on veut cibler un compte précis.</li>
 *   <li><b>Sans identifiant</b> (passkey) : rien à saisir. Le serveur rend un
 *       défi rangé par SA propre valeur ; l'authentificateur, via une clé
 *       <b>découvrable</b>, porte lui-même le {@code userHandle} qui désigne le
 *       compte. C'est l'expérience « présentez votre visage/doigt, on vous
 *       reconnaît » — sans jamais stocker de biométrie, ni faire de recherche
 *       1:N : une signature vérifiée et une lecture indexée par
 *       {@code credentialId}.</li>
 * </ul>
 *
 * L'identifiant n'est donc PLUS {@code @NotBlank} : absent ou vide déclenche le
 * flux passkey.
 */
@Data
public class BiometricAuthInitiateRequest {

    /**
     * Numéro de téléphone ou adresse de courriel — ou {@code null} pour une
     * connexion passkey sans identifiant.
     *
     * <p>Les deux formes sont acceptées, comme sur {@code /auth/admin/login} :
     * le client ne sait pas nécessairement par lequel le compte a été créé.
     */
    private String identifier;
}
