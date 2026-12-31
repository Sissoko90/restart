package com.restart.notification_service.repositories;

import com.restart.notification_service.entities.JetonDAppareil;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.UUID;

/** Les appareils joignables par push. */
@Repository
public interface JetonDAppareilRepository
        extends ReactiveCrudRepository<JetonDAppareil, UUID> {

    /** Tous les appareils d'une personne. Le push va vers chacun. */
    @Query("SELECT * FROM jeton_d_appareil WHERE destinataire_id = :destinataireId "
            + "ORDER BY vu_le DESC")
    Flux<JetonDAppareil> parDestinataire(String destinataireId);

    /**
     * L'appareil qui porte ce jeton, quel que soit son proprietaire.
     *
     * <h3>Pourquoi cette lecture avant {@code enregistrer}</h3>
     *
     * {@code enregistrer} DEPLACE le jeton vers le porteur courant via
     * {@code ON CONFLICT DO UPDATE} ; l'ancien titulaire disparait alors en
     * silence, et perd ses notifications (y compris ses alertes de securite)
     * sans le savoir. Pour l'en avertir, il faut connaitre son identifiant
     * AVANT l'ecriture : c'est ce que rend cette lecture.
     *
     * <p>La lecture et l'upsert ne sont pas atomiques entre eux, et ce n'est pas
     * requis : l'upsert reste la seule source de verite pour l'ecriture ; une
     * course entre deux enregistrements du meme jeton ne peut, au pire, que
     * dupliquer ou omettre une alerte — jamais corrompre la propriete du jeton.
     *
     * @return l'appareil existant, ou vide si ce jeton n'etait pas enregistre
     */
    @Query("SELECT * FROM jeton_d_appareil WHERE jeton = :jeton")
    Mono<JetonDAppareil> parJeton(String jeton);

    /**
     * Enregistre un appareil, ou DEPLACE son jeton vers un nouveau proprietaire.
     *
     * <h2>Le conflit porte sur le JETON SEUL, et c'est une regle de securite</h2>
     *
     * Un jeton designe un APPAREIL. Quand une seconde personne se connecte sur
     * le meme telephone, FCM lui attribue le meme jeton — et sans ce
     * deplacement, l'appareil continuerait de recevoir les notifications du
     * PREMIER proprietaire : ses codes de verification, ses alertes de
     * securite, le contenu de sa boite.
     *
     * <p>{@code destinataire_id} figure donc dans le {@code DO UPDATE} : le
     * jeton change de main, et la ligne precedente n'existe plus.
     *
     * <h2>Pourquoi {@code ON CONFLICT} et non une lecture puis une ecriture</h2>
     *
     * Deux enregistrements simultanes du meme jeton — un client qui redemarre
     * deux fois — se verraient tous deux absents, et le second echouerait sur
     * la contrainte d'unicite. PostgreSQL tranche sous le verrou de l'index.
     *
     * @return le nombre de lignes touchees, toujours 1
     */
    @Modifying
    @Query("""
            INSERT INTO jeton_d_appareil
                   (id, destinataire_id, jeton, plateforme, device_id, enregistre_le, vu_le)
            VALUES (:id, :destinataireId, :jeton, :plateforme, :deviceId,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT (jeton) DO UPDATE
               SET destinataire_id = EXCLUDED.destinataire_id,
                   plateforme = EXCLUDED.plateforme,
                   device_id = EXCLUDED.device_id,
                   vu_le = CURRENT_TIMESTAMP
            """)
    Mono<Long> enregistrer(UUID id, String destinataireId, String jeton, String plateforme,
                           String deviceId);

    /**
     * Retire les jetons d'une personne SUR un appareil donne.
     *
     * <h3>Pourquoi le couple, et pas le seul appareil</h3>
     *
     * Un identifiant d'appareil peut servir a plusieurs personnes sur un poste
     * partage. Couper par {@code device_id} seul retirerait aussi les jetons
     * d'une autre personne encore connectee sur le meme appareil. Le filtre sur
     * le destinataire garde la revocation au seul compte concerne.
     *
     * <p>Appele a la reception d'une revocation de session (auth-service),
     * jamais par un client : c'est pourquoi il n'y a pas de controle de
     * propriete par jeton ici — la decision vient d'un evenement de confiance,
     * pour le couple (personne, appareil) qu'il porte.
     *
     * @return le nombre de jetons retires, zero compris
     */
    @Modifying
    @Query("DELETE FROM jeton_d_appareil WHERE destinataire_id = :destinataireId "
            + "AND device_id = :deviceId")
    Mono<Long> retirerParAppareil(String destinataireId, String deviceId);

    /**
     * Retire un jeton, et SEULEMENT s'il appartient a cette personne.
     *
     * <h3>Le filtre sur le destinataire n'est pas une precaution de style</h3>
     *
     * Sans lui, n'importe quel porteur authentifie pourrait desinscrire
     * l'appareil de quelqu'un d'autre en devinant ou en interceptant son jeton
     * — donc le priver silencieusement de ses alertes de securite. C'est la
     * meme regle que partout ailleurs dans ce depot : la propriete se verifie
     * dans la requete, pas dans le controleur.
     *
     * @return le nombre de lignes supprimees : 0 si le jeton est inconnu OU
     *         appartient a un autre, et l'appelant ne doit pas distinguer les
     *         deux
     */
    @Query("DELETE FROM jeton_d_appareil WHERE jeton = :jeton "
            + "AND destinataire_id = :destinataireId")
    Mono<Long> retirerPour(String destinataireId, String jeton);

    /**
     * Retire un jeton que FCM a declare invalide, quel que soit son proprietaire.
     *
     * <p>Pas de filtre sur le destinataire ici, et c'est voulu : la decision
     * vient du FOURNISSEUR, qui ne connait que le jeton. Un jeton
     * {@code UNREGISTERED} designe une application desinstallee ou un jeton
     * remplace — il n'est plus joignable pour personne.
     *
     * <p>Sans cette purge, on pousse indefiniment vers des appareils disparus :
     * chaque notification paie un appel reseau et chaque compte rendu porte un
     * echec qui ne se reparera jamais.
     */
    @Modifying
    @Query("DELETE FROM jeton_d_appareil WHERE jeton = :jeton")
    Mono<Long> retirerJetonInvalide(String jeton);

    /**
     * Retire TOUS les appareils d'une personne.
     *
     * <h3>Deux usages, et le second compte autant que le premier</h3>
     *
     * Pour la personne : couper les notifications sur un telephone perdu, sans
     * acces a ce telephone.
     *
     * <p>Pour la plateforme : c'est ce qu'un effacement RGPD devra appeler. Un
     * jeton d'appareil identifie un telephone, donc une personne. Ce service
     * n'ecoute pas encore l'evenement d'effacement — la capacite existe, et
     * elle est deja exercee par un endpoint reel plutot que d'attendre en code
     * mort.
     *
     * @return le nombre d'appareils retires, zero compris
     */
    @Modifying
    @Query("DELETE FROM jeton_d_appareil WHERE destinataire_id = :destinataireId")
    Mono<Long> retirerTousPour(String destinataireId);

    /**
     * Les jetons dormants depuis une date.
     *
     * <p>Un client reenregistre son jeton a chaque demarrage : une date de
     * derniere vue ancienne signale une application desinstallee dont FCM n'a
     * pas encore signale l'invalidite.
     */
    @Modifying
    @Query("DELETE FROM jeton_d_appareil WHERE vu_le < :avant")
    Mono<Long> purgerLesDormants(LocalDateTime avant);
}
