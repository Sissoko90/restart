package com.restart.market_service.service.impl;

import com.restart.commons.notification.CanalDeNotification;
import com.restart.commons.notification.DemandeDeNotification;
import com.restart.commons.notification.IMessagerieSortante;
import com.restart.market_service.client.ClientProfilUtilisateur;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Map;

/**
 * Previent le vendeur d'une decision de moderation.
 *
 * <h2>Le defaut que ce composant ferme</h2>
 *
 * Un vendeur dont la boutique etait approuvee ou refusee ne recevait RIEN : il
 * devait revenir voir. Pour un refus, cela veut dire qu'il attend une reponse
 * qui est deja arrivee, et qu'il finit par redeposer le meme dossier.
 *
 * <h2>Une notification ne fait JAMAIS echouer une decision</h2>
 *
 * La decision est deja ecrite en base quand ce composant est appele. Propager
 * son erreur annulerait une moderation parce qu'un courriel n'est pas parti —
 * et le moderateur, voyant l'echec, la rendrait deux fois.
 *
 * <p>La non-remise est en revanche JOURNALISEE. C'est la difference entre
 * « cela peut echouer » et « cela echoue en silence », et ce depot a deja paye
 * quatre {@code .subscribe()} sans gestionnaire.
 *
 * <h2>L'adresse vient de user-service</h2>
 *
 * Jamais d'un champ saisi. Prevenir a une adresse que le vendeur aurait
 * lui-meme declaree permettrait de faire partir un courriel au nom de la
 * plateforme vers n'importe qui.
 *
 * <h2>Urgence NORMALE</h2>
 *
 * Une decision de moderation importe, mais elle ne conditionne l'acces de
 * personne a son compte. {@code CRITIQUE} emprunte le compte d'expedition
 * dedie, dont la reputation est reservee a ce qui bloque quelqu'un dehors.
 */
@Component
public class NotificateurDeDecision {

    private static final Logger log = LoggerFactory.getLogger(NotificateurDeDecision.class);

    static final String MODELE_BOUTIQUE = "market.boutique-decision";
    // Approbation : gabarit SANS champ motif (une approbation n'a rien a expliquer).
    static final String MODELE_BOUTIQUE_APPROBATION = "market.boutique-approbation";
    static final String MODELE_PRODUIT = "market.produit-decision";
    static final String MODELE_PRODUIT_APPROBATION = "market.produit-approbation";
    static final String MODELE_AVIS = "market.avis-decision";
    static final String MODELE_AVIS_APPROBATION = "market.avis-approbation";

    /**
     * Ce qu'on affiche quand le moderateur n'a pas laisse de motif.
     *
     * <p>Une ligne VIDE dans un courriel se lit comme une erreur d'envoi. Un
     * tiret dit « il n'y en a pas », ce qui est l'information exacte — une
     * approbation n'a rien a expliquer.
     */
    private static final String SANS_MOTIF = "Non précisé";

    private final IMessagerieSortante messagerie;
    private final ClientProfilUtilisateur profils;
    private final PublicateurDeNotificationMarket publicateur;

    public NotificateurDeDecision(IMessagerieSortante messagerie,
                                  ClientProfilUtilisateur profils,
                                  PublicateurDeNotificationMarket publicateur) {
        this.messagerie = messagerie;
        this.profils = profils;
        this.publicateur = publicateur;
    }

    /** Une decision sur une boutique. */
    public Mono<Void> boutique(String authUserId, String nomBoutique, Sens sens,
                               String motif) {
        // Une APPROBATION n'a pas de motif a afficher : gabarit dedie, variables
        // sans « motif » (le gabarit d'approbation ne la reclame pas). Un refus ou
        // une suspension gardent le motif, seule indication de ce qu'il faut refaire.
        boolean approuve = sens == Sens.APPROUVE;
        String modele = approuve ? MODELE_BOUTIQUE_APPROBATION : MODELE_BOUTIQUE;
        Map<String, String> variables = approuve
                ? Map.of("nomBoutique", texte(nomBoutique),
                        "suite", sens.suitePourUneBoutique())
                : Map.of("nomBoutique", texte(nomBoutique),
                        "decision", sens.libelle(),
                        "motif", texte(motif, SANS_MOTIF),
                        "suite", sens.suitePourUneBoutique());
        return envoyer(authUserId, modele, variables, "decision de boutique")
                .then(tempsReel(authUserId, modele, variables));
    }

    /** Une decision sur un article. */
    public Mono<Void> produit(String authUserId, String nomProduit, Sens sens, String motif) {
        // Comme la boutique : une APPROBATION n'affiche pas de motif (gabarit dedie).
        boolean approuve = sens == Sens.APPROUVE;
        String modele = approuve ? MODELE_PRODUIT_APPROBATION : MODELE_PRODUIT;
        Map<String, String> variables = approuve
                ? Map.of("nomProduit", texte(nomProduit),
                        "suite", sens.suitePourUnArticle())
                : Map.of("nomProduit", texte(nomProduit),
                        "decision", sens.libelle(),
                        "motif", texte(motif, SANS_MOTIF),
                        "suite", sens.suitePourUnArticle());
        return envoyer(authUserId, modele, variables, "decision d'article")
                .then(tempsReel(authUserId, modele, variables));
    }

    /** Une decision sur un avis : previent son AUTEUR (courriel + in-app). */
    public Mono<Void> avis(String authUserId, Sens sens, String motif) {
        boolean approuve = sens == Sens.APPROUVE;
        String modele = approuve ? MODELE_AVIS_APPROBATION : MODELE_AVIS;
        Map<String, String> variables = approuve
                ? Map.of()
                : Map.of("motif", texte(motif, SANS_MOTIF));
        return envoyer(authUserId, modele, variables, "decision d'avis")
                .then(tempsReel(authUserId, modele, variables));
    }

    /**
     * La MEME decision, aussi en IN_APP + WEBSOCKET : la notification apparait
     * dans le panneau du vendeur, et le clic le mene a la bonne page (le lien est
     * calcule par notification-service via {@code CalculateurDeLien}). Le courriel
     * ci-dessus laisse une trace durable ; ceci la rend visible tout de suite.
     * Best-effort — ne fait jamais echouer la decision (deja en base).
     */
    private Mono<Void> tempsReel(String authUserId, String modele,
                                 Map<String, String> variables) {
        if (authUserId == null || authUserId.isBlank()) {
            return Mono.empty();
        }
        return publicateur.publier(DemandeDeNotification.tempsReel(
                authUserId, modele, variables, "market-service"));
    }

    private Mono<Void> envoyer(String authUserId, String modele,
                               Map<String, String> variables, String libelle) {
        if (authUserId == null || authUserId.isBlank()) {
            return Mono.empty();
        }
        return profils.pour(authUserId)
                .flatMap(profil -> Mono.justOrEmpty(profil.adresse()))
                .flatMap(adresse -> messagerie.envoyer(new IMessagerieSortante.Demande(
                                CanalDeNotification.COURRIEL, adresse, modele, variables,
                                DemandeDeNotification.Urgence.NORMALE))
                        .doOnNext(remis -> {
                            if (!remis) {
                                // NI l'adresse NI l'identifiant : ce journal
                                // part vers Loki, et les deux sont des donnees
                                // personnelles.
                                log.warn("Courriel NON remis : {}", libelle);
                            }
                        }))
                .doOnError(erreur -> log.warn("Notification impossible ({}) : {}",
                        erreur.getClass().getSimpleName(), libelle))
                // Une decision deja ecrite ne doit pas etre annulee parce qu'un
                // courriel n'est pas parti.
                .onErrorResume(erreur -> Mono.empty())
                .then();
    }

    private static String texte(String valeur) {
        return texte(valeur, "");
    }

    private static String texte(String valeur, String defaut) {
        return valeur == null || valeur.isBlank() ? defaut : valeur.trim();
    }

    /**
     * Le sens d'une decision, DEJA TRADUIT.
     *
     * <h3>Pourquoi ici et non dans le modele</h3>
     *
     * Mettre {@code APPROUVEE} dans un courriel ferait lire une valeur
     * d'enumeration a quelqu'un qui vend du tissu. Et le modele ne peut pas
     * traduire : la substitution est litterale, par choix — un moteur capable
     * de conditionnelles serait un moteur capable d'evaluer.
     */
    public enum Sens {

        APPROUVE("approuvee",
                "Elle est desormais visible dans le catalogue.",
                "Il est desormais visible dans le catalogue."),

        REJETE("refusee",
                "Corrigez ce qui est indique ci-dessus, puis soumettez a nouveau.",
                "Corrigez ce qui est indique ci-dessus, puis soumettez a nouveau."),

        SUSPENDU("suspendue",
                "Vos articles ne sont plus visibles le temps de la verification.",
                "Il n'est plus visible le temps de la verification.");

        private final String libelle;
        private final String suiteBoutique;
        private final String suiteArticle;

        Sens(String libelle, String suiteBoutique, String suiteArticle) {
            this.libelle = libelle;
            this.suiteBoutique = suiteBoutique;
            this.suiteArticle = suiteArticle;
        }

        String libelle() {
            return libelle;
        }

        String suitePourUneBoutique() {
            return suiteBoutique;
        }

        String suitePourUnArticle() {
            return suiteArticle;
        }
    }
}
