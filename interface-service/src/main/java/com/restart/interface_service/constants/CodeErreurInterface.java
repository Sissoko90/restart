package com.restart.interface_service.constants;

import com.restart.commons.erreur.CodeErreur;
import org.springframework.http.HttpStatus;

/**
 * Catalogue des codes d'erreur PROPRE à interface-service.
 *
 * <p>Avant, ce service n'avait aucun catalogue : il rendait des génériques
 * (« BAD_REQUEST », « Erreur interne ») et du {@code {"error":"…"}} brut, et les
 * codes vivaient en chaînes littérales éparpillées dans les {@code throw}. Ici,
 * chaque échec a un code stable, un message français et un statut HTTP.
 *
 * <p>Contrairement à auth-service (statut déduit du préfixe), les statuts
 * d'interface-service varient trop (401/403/404/409/410/500/503) pour une règle
 * par préfixe : chaque entrée porte donc explicitement son {@link HttpStatus}.
 *
 * <p>Préfixes : {@code MAINT_} console de secours, {@code ADMIN_} administration,
 * {@code KEY_} clés de signature JWT, {@code JWT_} jetons internes,
 * {@code USR_}/{@code PRJ_} surfaces développeur, {@code VAL_}/{@code SYS_}
 * validation et système.
 */
public enum CodeErreurInterface implements CodeErreur {

    // ---- Console de secours (« bris de glace ») — MaintenanceController -------
    // Un SEUL code pour les cinq causes de refus de /maintenance/auth : pas
    // d'oracle (secret admin, clé de maintenance, numéro, mot de passe, TOTP).
    MAINT_AUTH_REFUSEE("MAINT_1001", "Authentification refusée", HttpStatus.UNAUTHORIZED),
    MAINT_RECOVERY_SECRET_INVALIDE("MAINT_1002", "Clé de récupération incorrecte", HttpStatus.UNAUTHORIZED),
    MAINT_MOT_DE_PASSE_INCORRECT("MAINT_1003", "Mot de passe incorrect", HttpStatus.UNAUTHORIZED),
    MAINT_ADMIN_INTROUVABLE("MAINT_1004", "Compte administrateur introuvable", HttpStatus.NOT_FOUND),
    MAINT_INTERNE("MAINT_1005", "Erreur interne de la maintenance", HttpStatus.INTERNAL_SERVER_ERROR),

    // ---- Administration — AdminController -------------------------------------
    ADMIN_AUTH_REFUSEE("ADMIN_2001", "Identifiants invalides", HttpStatus.UNAUTHORIZED),
    ADMIN_CHAMPS_REQUIS("ADMIN_2002", "Champs obligatoires manquants", HttpStatus.BAD_REQUEST),
    ADMIN_2FA_DEJA_ACTIF("ADMIN_2003",
            "Le second facteur est déjà actif. Passez par /maintenance/regenerate-totp pour le réinitialiser.",
            HttpStatus.CONFLICT),
    ADMIN_SECRET_TOTP_ABSENT("ADMIN_2004", "Aucun secret TOTP généré pour ce compte", HttpStatus.CONFLICT),
    ADMIN_TOKEN_CONFIRMATION_EXPIRE("ADMIN_2005", "Lien de confirmation expiré", HttpStatus.GONE),
    ADMIN_TOKEN_CONFIRMATION_INVALIDE("ADMIN_2006", "Lien de confirmation invalide", HttpStatus.NOT_FOUND),
    ADMIN_ACTION_INVALIDE("ADMIN_2007", "Action invalide", HttpStatus.BAD_REQUEST),
    ADMIN_INTERNE("ADMIN_2008", "Erreur lors de la confirmation", HttpStatus.INTERNAL_SERVER_ERROR),
    ADMIN_COMPTE_INTROUVABLE("ADMIN_2009", "Aucun compte administrateur pour cette adresse", HttpStatus.NOT_FOUND),
    // Guidage du flux « c'est moi » : messages rendus à l'utilisateur, mais sous
    // le code unique ADMIN_AUTH_REFUSEE (forcé par /admin/login) — le message
    // guide, le code ne distingue pas (voir AdminController.adminLogin).
    ADMIN_CONFIRMATION_EN_ATTENTE("ADMIN_2010",
            "Compte en attente de confirmation. Veuillez vérifier votre email pour confirmer si c'est vous.",
            HttpStatus.UNAUTHORIZED),
    ADMIN_CONFIRMATION_ENVOYEE("ADMIN_2011",
            "Tentative de connexion détectée. Un email de confirmation a été envoyé. Veuillez confirmer si c'est vous.",
            HttpStatus.UNAUTHORIZED),

    // ---- Clés de signature JWT — DevKeyManagementController -------------------
    KEY_ROTATION_REFUSEE("KEY_3001", "Rotation des clés refusée", HttpStatus.CONFLICT),
    KEY_ROTATION_ECHEC("KEY_3002", "Échec de la rotation des clés", HttpStatus.INTERNAL_SERVER_ERROR),

    // ---- Jetons internes (autorité JWT) — InternalJwtController ---------------
    JWT_SECRET_INTERNE_INVALIDE("JWT_4001", "Secret interne invalide", HttpStatus.FORBIDDEN),
    JWT_GENERATION_ECHEC("JWT_4002", "Échec de génération du jeton", HttpStatus.INTERNAL_SERVER_ERROR),
    JWT_REFRESH_INVALIDE("JWT_4003", "Jeton de rafraîchissement invalide", HttpStatus.UNAUTHORIZED),
    JWT_JTI_REQUIS("JWT_4004", "Identifiant de jeton (jti) requis", HttpStatus.BAD_REQUEST),
    JWT_REVOCATION_ECHEC("JWT_4005", "Échec de la révocation du jeton", HttpStatus.INTERNAL_SERVER_ERROR),
    JWT_SUJET_INVALIDE("JWT_4006", "Jeton invalide", HttpStatus.UNAUTHORIZED),

    // ---- Surfaces développeur (utilisateurs / projets) ------------------------
    USR_INTROUVABLE("USR_5001", "Utilisateur non trouvé", HttpStatus.NOT_FOUND),
    USR_DEJA_EXISTANT("USR_5002", "Un utilisateur avec cet email existe déjà", HttpStatus.CONFLICT),
    USR_IDENTIFIANT_INVALIDE("USR_5003", "Format d'identifiant invalide", HttpStatus.BAD_REQUEST),
    USR_IDENTIFIANTS_INVALIDES("USR_5004", "Identifiants invalides", HttpStatus.UNAUTHORIZED),
    USR_OTP_INVALIDE("USR_5005", "Code de vérification invalide", HttpStatus.BAD_REQUEST),
    USR_OTP_EXPIRE("USR_5006", "Code de vérification expiré", HttpStatus.BAD_REQUEST),
    USR_MOTS_DE_PASSE_DIFFERENTS("USR_5007", "Les mots de passe ne correspondent pas", HttpStatus.BAD_REQUEST),
    USR_CGU_NON_ACCEPTEES("USR_5008", "Vous devez accepter les conditions d'utilisation", HttpStatus.BAD_REQUEST),
    USR_COMPTE_VERROUILLE("USR_5009", "Compte temporairement verrouillé", HttpStatus.FORBIDDEN),
    USR_COMPTE_VERROUILLE_DEFINITIF("USR_5010", "Compte définitivement verrouillé", HttpStatus.FORBIDDEN),
    USR_REFRESH_INVALIDE("USR_5011", "Jeton de rafraîchissement invalide", HttpStatus.UNAUTHORIZED),
    USR_TOKEN_INVALIDE("USR_5012", "Jeton de réinitialisation invalide ou expiré", HttpStatus.BAD_REQUEST),

    PRJ_NOM_EXISTANT("PRJ_6001", "Un projet avec ce nom existe déjà", HttpStatus.CONFLICT),
    PRJ_LIMITE_ATTEINTE("PRJ_6002", "Limite de projets atteinte", HttpStatus.FORBIDDEN),

    // ---- Transverses ----------------------------------------------------------
    RESSOURCE_INTROUVABLE("RES_7001", "Ressource introuvable", HttpStatus.NOT_FOUND),
    VALIDATION("VAL_8001", "Erreurs de validation", HttpStatus.BAD_REQUEST),
    SERVICE_INDISPONIBLE("SYS_9001", "Service momentanément indisponible", HttpStatus.SERVICE_UNAVAILABLE),
    ERREUR_METIER("SYS_9002", "Requête invalide", HttpStatus.BAD_REQUEST),
    ERREUR_INTERNE("SYS_9003", "Une erreur interne s'est produite", HttpStatus.INTERNAL_SERVER_ERROR);

    private final String code;
    private final String message;
    private final HttpStatus statut;

    CodeErreurInterface(String code, String message, HttpStatus statut) {
        this.code = code;
        this.message = message;
        this.statut = statut;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public String messageParDefaut() {
        return message;
    }

    @Override
    public HttpStatus statut() {
        return statut;
    }
}
