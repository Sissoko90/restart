package com.restart.market_service.security;

import com.restart.market_service.cache.CacheDePortee;
import com.restart.market_service.client.ClientProfilUtilisateur;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.repository.BoutiqueRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.util.Optional;

/**
 * Construit la {@link PorteeDuCatalogue} du demandeur.
 *
 * <h2>Trois sources, et aucune n'est la requete</h2>
 *
 * <ul>
 *   <li>le JETON donne l'identite et le role d'administration ;</li>
 *   <li>la BASE donne la boutique, donc la qualite de professionnel ;</li>
 *   <li>user-service donne le PAYS.</li>
 * </ul>
 *
 * <p>Rien ne vient du corps ni des parametres de la requete. C'est la propriete
 * qui fait tenir tout l'edifice : un particulier ne peut pas se declarer
 * professionnel, ni se declarer d'un autre pays.
 *
 * <h2>L'administrateur ne paie pas les deux appels</h2>
 *
 * Il voit tout : ni sa boutique ni son pays n'entrent dans la decision. Les
 * resoudre quand meme ferait deux allers-retours pour une portee qui les
 * ignore — et ferait dependre la file de moderation de la sante de
 * user-service.
 */
@Component
public class ResolveurDePortee {

    /** Le role d'administration, tel que la chaine de securite le nomme. */
    static final String ROLE_ADMIN = "ROLE_ADMIN";

    private final BoutiqueRepository boutiques;
    private final ClientProfilUtilisateur profils;
    private final CacheDePortee cache;

    /**
     * Le pays servi quand la portee n'en porte aucun.
     *
     * <h3>POURQUOI IL FAUT UNE VALEUR</h3>
     *
     * {@link PorteeDuCatalogue#CLAUSE_SQL} finit par {@code p.pays = :pays}. En
     * SQL, {@code x = NULL} ne vaut pas faux mais <b>INCONNU</b> : la branche
     * n'est jamais franchie, et une portee sans pays ne voit donc <b>aucun
     * article</b>. La decision unitaire {@code voit()} dit la meme chose, par un
     * {@code pays != null &&} explicite. Les deux concordent, et les deux
     * rendent un catalogue vide — une page qui ressemble a un catalogue sans
     * article plutot qu'a un refus.
     *
     * <p>Un compte authentifie dont user-service ignore le pays tombait deja
     * dedans, et le cas n'avait pas ete vu.
     *
     * <h3>POURQUOI UN PAYS PAR DEFAUT ET NON « TOUS LES PAYS »</h3>
     *
     * Laisser une portee sans pays voir tous les pays <b>retournerait</b> la
     * regle : il suffirait de se deconnecter pour voir plus, et la frontiere que
     * ce service defend tomberait d'elle-meme. Un pays par defaut donne au
     * contraire la vue la <b>moins</b> privilegiee qui existe — on ne gagne
     * jamais rien en perdant son jeton.
     *
     * <p>Configurable, et non code en dur : la plateforme s'ouvrira a d'autres
     * pays, et ce choix est commercial. Le defaut couvre le marche d'origine
     * pour qu'une absence de configuration ne vide pas le catalogue, c'est-a-dire
     * ne reproduise pas le defaut qu'on corrige ici.
     */
    private final String paysParDefaut;

    public ResolveurDePortee(BoutiqueRepository boutiques,
                             ClientProfilUtilisateur profils,
                             CacheDePortee cache,
                             @Value("${market.catalogue.pays-par-defaut:ML}") String paysParDefaut) {
        this.boutiques = boutiques;
        this.profils = profils;
        this.cache = cache;
        this.paysParDefaut = paysParDefaut == null || paysParDefaut.isBlank() ? "ML" : paysParDefaut;
    }

    /**
     * La portee du porteur courant, visiteur anonyme compris.
     *
     * <h3>LA PREMISSE A CHANGE, ET CE COMMENTAIRE LA REMPLACE</h3>
     *
     * Ce code portait : « la chaine exige {@code authenticated()} partout : un
     * contexte vide ne devrait pas arriver. S'il arrive, la portee est VIDE —
     * donc aucun produit visible. Jamais une portee par defaut qui montrerait
     * quelque chose. »
     *
     * <p>C'etait juste tant que le catalogue exigeait un compte. Il est
     * desormais consultable sans — un visiteur doit pouvoir parcourir les
     * articles avant d'en avoir un, comme sur toute place de marche. Un contexte
     * vide est donc un cas <b>normal</b>, et non plus une anomalie.
     *
     * <h3>CE QUI TIENT ENCORE LA PORTE</h3>
     *
     * Le raisonnement « fermer par defaut » n'est pas abandonne, il est deplace
     * d'un cran : seuls les GET du catalogue sont declares sans jeton, a la
     * passerelle comme dans {@code SecurityConfig}. Sur tout autre chemin, la
     * chaine refuse <b>avant</b> d'arriver ici, et un contexte vide reste
     * impossible. La portee anonyme ne peut donc etre atteinte que la ou elle
     * est voulue.
     *
     * <p>Et elle est la plus etroite qui existe : aucun compte, aucune boutique,
     * pas professionnelle, pas administratrice. Un anonyme voit exactement les
     * articles publics et approuves du pays par defaut — jamais plus que le
     * moindre compte connecte.
     */
    public Mono<PorteeDuCatalogue> courante() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(Authentication::isAuthenticated)
                .flatMap(this::pour)
                .switchIfEmpty(Mono.fromSupplier(this::porteeAnonyme));
    }

    /**
     * La portee de la VITRINE publique : comme {@link #courante()}, MAIS sans la
     * derogation administrateur. La vitrine est l'etalage ; un administrateur y
     * voit exactement ce qu'un acheteur voit (boutiques approuvees, articles
     * APPROUVES, son pays), jamais les articles en attente de moderation. Le
     * « voit tout » reste reserve aux ecrans de moderation {@code /admin/market/*}.
     *
     * <p>Sans cela, un administrateur qui parcourt l'accueil voyait des articles
     * non approuves apparaitre dans « Populaires » et le catalogue : la vitrine
     * donnait la vue du moderateur, pas celle du client.
     */
    public Mono<PorteeDuCatalogue> couranteVitrine() {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(Authentication::isAuthenticated)
                .flatMap(auth -> cache.lire(auth.getName(), false)
                        .switchIfEmpty(Mono.defer(() -> calculer(auth.getName()))
                                .flatMap(portee -> cache.ecrire(portee).thenReturn(portee))))
                .switchIfEmpty(Mono.fromSupplier(this::porteeAnonyme));
    }

    /** La portee d'un visiteur sans jeton. Visible pour les tests. */
    PorteeDuCatalogue porteeAnonyme() {
        return new PorteeDuCatalogue(null, paysParDefaut, null, false, false);
    }

    private Mono<PorteeDuCatalogue> pour(Authentication authentification) {
        String authUserId = authentification.getName();
        boolean administrateur = authentification.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(ROLE_ADMIN::equals);

        if (administrateur) {
            return Mono.just(PorteeDuCatalogue.administrateur(authUserId));
        }

        return cache.lire(authUserId, false)
                .switchIfEmpty(Mono.defer(() -> calculer(authUserId))
                        .flatMap(portee -> cache.ecrire(portee).thenReturn(portee)));
    }

    /**
     * Les deux appels sortants, EN PARALLELE.
     *
     * <p>Ils sont independants : la boutique vient de la base locale, le pays
     * de user-service. Les enchainer ajouterait le delai de l'un a celui de
     * l'autre sur le chemin de chaque requete non mise en cache.
     *
     * <h3>{@code boutiqueId} est pose des qu'une boutique EXISTE</h3>
     *
     * Pas seulement quand elle est approuvee, et la distinction est le coeur du
     * cycle de validation : un vendeur dont la boutique est encore en attente
     * doit voir SES produits pour les corriger. C'est la deuxieme branche de la
     * clause SQL. {@code professionnel}, lui, n'est vrai qu'une fois la
     * boutique approuvee — c'est lui qui ouvre le catalogue des autres pays et
     * les prix de gros.
     *
     * <h3>{@code Optional} et non un {@code null} dans le zip</h3>
     *
     * {@code Mono.zip} abandonne des qu'une de ses sources est vide, et ne
     * transporte aucun nul. Sans cette enveloppe, un compte SANS boutique —
     * le cas le plus courant — produirait un {@code Mono} vide, donc une
     * portee absente, donc un catalogue vide pour tous les particuliers.
     */
    /**
     * La portee d'un compte NOMME, hors du contexte de securite courant.
     *
     * <h3>Pourquoi {@link #courante()} ne suffit pas</h3>
     *
     * {@code courante()} lit le contexte de securite de la requete. Sur un appel
     * interne venu d'order-service, ce contexte porte l'APPELANT INTERNE et non
     * l'acheteur : la portee calculee serait celle du service, pas celle de la
     * personne.
     *
     * <h3>Pourquoi ce calcul n'est pas delegue a order-service</h3>
     *
     * Parce que la boutique d'un compte et sa qualite de professionnel vivent
     * ICI. Laisser l'appelant annoncer une portee lui permettrait de se
     * declarer professionnel et d'acheter un article qui ne lui est pas
     * destine. Il ne transmet donc qu'un identifiant, et ce service conclut.
     *
     * <p>C'est la meme raison qui fait que la regle de visibilite n'a qu'un
     * detenteur : {@code PorteeDuCatalogue}, surveille par
     * {@code RegleDeVisibiliteUniqueTest}.
     */
    public Mono<PorteeDuCatalogue> pourLeCompte(String authUserId) {
        if (authUserId == null || authUserId.isBlank()) {
            return Mono.error(new IllegalArgumentException(
                    "Portee demandee sans identifiant de compte"));
        }
        return calculer(authUserId);
    }

    /**
     * La portee d'un compte NOMME, ou la portee ANONYME si l'identifiant manque.
     *
     * <h3>Pourquoi une variante tolerante a l'anonyme</h3>
     *
     * {@link #pourLeCompte(String)} refuse un identifiant vide, et c'est juste
     * pour {@code /decrire} : afficher un panier suppose un acheteur. La
     * revalidation d'un rail de recommandation, elle, peut venir d'un VISITEUR
     * sans compte — la vitrine est publique. Un identifiant absent n'y est donc
     * pas une erreur mais le cas anonyme, dont la portee est la plus etroite qui
     * existe ({@link #porteeAnonyme()}, pays par defaut, aucune boutique).
     *
     * <p>Comme {@link #couranteVitrine()}, cette resolution n'accorde JAMAIS la
     * derogation administrateur : un rail est un etalage, et un administrateur y
     * voit ce qu'un client voit — jamais un article en attente de moderation.
     * {@code pourLeCompte} passe par {@code calculer}, qui n'applique pas la
     * derogation ; l'anonyme non plus. Les deux branches restent donc « vitrine ».
     */
    public Mono<PorteeDuCatalogue> pourLeCompteOuAnonyme(String authUserId) {
        if (authUserId == null || authUserId.isBlank()) {
            return Mono.just(porteeAnonyme());
        }
        return calculer(authUserId);
    }

    private Mono<PorteeDuCatalogue> calculer(String authUserId) {
        Mono<Optional<Boutique>> boutique = boutiques.findByAuthUserId(authUserId)
                .map(Optional::of)
                .defaultIfEmpty(Optional.empty());

        return Mono.zip(boutique, profils.pour(authUserId))
                .map(paire -> {
                    Boutique sienne = paire.getT1().orElse(null);
                    // Un pays absent ne doit pas vider le catalogue : voir le
                    // champ `paysParDefaut`. user-service peut ne pas connaitre
                    // le pays d'un compte neuf, et c'est un cas normal.
                    String pays = paire.getT2().pays();
                    return new PorteeDuCatalogue(
                            authUserId,
                            pays == null || pays.isBlank() ? paysParDefaut : pays,
                            sienne == null ? null : sienne.getId(),
                            sienne != null && sienne.estProfessionnelle(),
                            false);
                });
    }
}
