package com.restart.commons.session;

/**
 * Noms des files d'événements de session, partagés pour éviter la divergence.
 *
 * <p>Même raison que {@code ErasureTopics} : une faute de frappe dans un nom de
 * topic ne lève aucune erreur. Le consommateur s'abonne à une file vide et
 * n'agit jamais — exactement la panne silencieuse que ce dépôt a déjà connue
 * (trois conventions de clés différentes pour la liste noire d'IP).
 */
public final class SessionTopics {

    /**
     * Révocation d'une session liée à un appareil — publiée par auth-service à
     * la déconnexion (et à toute fermeture de session ciblant un appareil),
     * consommée par notification-service pour cesser de pousser vers cet
     * appareil.
     */
    public static final String SESSION_REVOKED = "session.revoked";

    private SessionTopics() {
    }
}
