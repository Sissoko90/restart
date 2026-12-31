package com.restart.market_service.repository;

import com.restart.market_service.entities.Produit;
import com.restart.market_service.security.PorteeDuCatalogue;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.UUID;

/**
 * Les produits, TOUJOURS filtres par la portee du demandeur.
 *
 * <h2>Aucune methode ne rend un produit sans portee</h2>
 *
 * Y compris la lecture unitaire. Une methode « technique » qui rendrait un
 * produit par son identifiant seul finirait par etre appelee depuis un
 * controleur — c'est ainsi que naissent les failles d'acces direct a un objet,
 * et ce depot en a deja corrige sur deux services.
 *
 * <p>Les seules exceptions sont les ecritures de moderation, qui portent leur
 * propre controle de role, et la reconciliation des agregats d'avis, qui ne
 * rend aucun produit.
 *
 * <h2>La clause de visibilite n'est pas recopiee</h2>
 *
 * Elle vient de {@link PorteeDuCatalogue#CLAUSE_SQL}, concatenee a la
 * compilation. {@code RegleDeVisibiliteUniqueTest} refuse qu'une requete de ce
 * module filtre sur {@code visibilite} ou {@code statut_moderation} autrement.
 */
@Repository
public interface ProduitRepository extends ReactiveCrudRepository<Produit, UUID> {

    /**
     * Le catalogue, page par page, avec ses TROIS criteres optionnels.
     *
     * <p>{@code LIMIT}/{@code OFFSET} et non un curseur : l'ecran attend un
     * numero de page. Le cout de l'OFFSET profond est connu et accepte tant que
     * la recherche reste filtree par pays et categorie.
     *
     * <h3>Pourquoi UNE requete et non une par combinaison</h3>
     *
     * Il y en avait deux — une pour le catalogue, une pour la recherche — et
     * leurs criteres avaient DIVERGE : la variante « recherche » ne portait pas
     * {@code categorieId}. Choisir un rayon puis taper un mot rendait donc tout
     * le catalogue, le rayon reste affiche a l'ecran comme s'il filtrait. Le
     * meme defaut avait deja frappe le COUNT, qui ignorait le terme et
     * annoncait quarante-neuf pages vides.
     *
     * <p>C'est la forme exacte que la javadoc de {@link PorteeDuCatalogue}
     * decrit : des conditions recopiees finissent par diverger. La reponse est
     * la meme ici — un seul endroit, trois criteres neutralises par
     * {@code :x IS NULL}, et un COUNT qui porte litteralement les memes lignes.
     *
     * <h3>{@code ESCAPE} est EXPLICITE</h3>
     *
     * PostgreSQL prend deja l'antislash par defaut, donc cette clause ne change
     * rien aujourd'hui. Elle est ecrite parce que le caractere d'echappement
     * est une convention du moteur, et que {@code ProduitServiceImpl} echappe
     * de son cote en SUPPOSANT laquelle : enoncer l'hypothese la rend
     * verifiable, et {@code RechercheEchappeeTest} la verifie.
     *
     * <h3>{@code vitrineId} n'elargit JAMAIS la portee</h3>
     *
     * Il vient de la requete HTTP, donc d'un inconnu. Il est pose en
     * INTERSECTION de la clause de visibilite, jamais en alternative : demander
     * la vitrine d'une boutique suspendue rend une page vide, pas ses articles.
     * Ne pas confondre avec {@code boutiqueId}, qui est la boutique DU
     * DEMANDEUR, lue dans sa portee et non dans l'URL.
     *
     * @param vitrineId la boutique dont on veut la vitrine, ou {@code null}
     */
    @Query("SELECT p.* FROM produit p JOIN boutique b ON b.id = p.boutique_id "
            + "WHERE " + PorteeDuCatalogue.CLAUSE_SQL
            + " AND (:categorieId IS NULL OR p.categorie_id = :categorieId) "
            + " AND (:vitrineId IS NULL OR p.boutique_id = :vitrineId) "
            + " AND (:motif IS NULL OR p.nom ILIKE :motif ESCAPE '\\' "
            + "     OR p.description ILIKE :motif ESCAPE '\\') "
            + "ORDER BY p.created_at DESC LIMIT :limite OFFSET :decalage")
    Flux<Produit> catalogue(boolean administrateur, UUID boutiqueId, boolean professionnel,
                            String pays, UUID categorieId, UUID vitrineId,
                            String motif, int limite, int decalage);

    /**
     * Le nombre total, pour que l'ecran sache combien de pages il reste.
     *
     * <p>Les conditions sont RECOPIEES de {@link #catalogue} — c'est la seule
     * duplication qui reste, et elle est inevitable : R2DBC ne compose pas deux
     * {@code @Query}. Toute modification de l'une doit toucher l'autre, et
     * {@code CriteresDuCatalogueTest} refuse qu'elles divergent.
     */
    @Query("SELECT COUNT(*) FROM produit p JOIN boutique b ON b.id = p.boutique_id "
            + "WHERE " + PorteeDuCatalogue.CLAUSE_SQL
            + " AND (:categorieId IS NULL OR p.categorie_id = :categorieId) "
            + " AND (:vitrineId IS NULL OR p.boutique_id = :vitrineId) "
            + " AND (:motif IS NULL OR p.nom ILIKE :motif ESCAPE '\\' "
            + "     OR p.description ILIKE :motif ESCAPE '\\')")
    Mono<Long> compterLeCatalogue(boolean administrateur, UUID boutiqueId,
                                  boolean professionnel, String pays, UUID categorieId,
                                  UUID vitrineId, String motif);

    /**
     * Un produit par son identifiant, SI la portee le permet.
     *
     * <p>Rend vide quand elle ne le permet pas, ce que la couche web traduit en
     * 404 — jamais 403.
     */
    @Query("SELECT p.* FROM produit p JOIN boutique b ON b.id = p.boutique_id "
            + "WHERE p.id = :id AND " + PorteeDuCatalogue.CLAUSE_SQL)
    Mono<Produit> parIdentifiantVisible(UUID id, boolean administrateur, UUID boutiqueId,
                                        boolean professionnel, String pays);

    /**
     * Les produits d'une LISTE d'identifiants, filtres par la meme portee.
     *
     * <h3>Pourquoi un lot, et par la MEME clause</h3>
     *
     * La recommandation propose des candidats populaires qu'il faut revalider
     * avant de les rendre : un produit supprime, en attente de moderation, ou
     * d'une boutique suspendue ne doit JAMAIS apparaitre dans un rail. La reco vit
     * dans un autre service ; sans ce point d'entree, elle recopierait la regle de
     * visibilite — exactement ce que {@link PorteeDuCatalogue} interdit.
     *
     * <p>Elle passe donc par {@link PorteeDuCatalogue#CLAUSE_SQL}, la clause
     * unique, comme {@link #catalogue} et {@link #parIdentifiantVisible}. Un
     * identifiant dont la portee ne permet pas la vue est simplement ABSENT du
     * resultat — jamais une erreur : une liste de candidats peut legitimement
     * contenir un produit devenu invisible depuis le dernier calcul.
     *
     * <p>L'ordre du resultat n'est pas significatif : l'appelant reordonne par son
     * score de popularite.
     */
    @Query("SELECT p.* FROM produit p JOIN boutique b ON b.id = p.boutique_id "
            + "WHERE p.id IN (:ids) AND " + PorteeDuCatalogue.CLAUSE_SQL)
    Flux<Produit> parIdentifiantsVisibles(Collection<UUID> ids, boolean administrateur,
                                          UUID boutiqueId, boolean professionnel, String pays);

    /** La vitrine d'une boutique, telle que son proprietaire la voit. */
    @Query("SELECT * FROM produit WHERE boutique_id = :boutiqueId "
            + "ORDER BY created_at DESC LIMIT :limite OFFSET :decalage")
    Flux<Produit> parBoutique(UUID boutiqueId, int limite, int decalage);

    /**
     * TOUS les articles d'une boutique, sans pagination — pour la vue stock du
     * vendeur, qui agrege les declinaisons de toute la boutique. Pas de clause de
     * visibilite : le proprietaire voit son stock quel que soit l'etat de l'article.
     */
    Flux<Produit> findByBoutiqueId(UUID boutiqueId);

    /**
     * Le nombre d'articles d'une boutique.
     *
     * <h3>Le defaut que cette methode ferme</h3>
     *
     * {@code mesProduits} construisait sa page avec
     * {@code PageResponse.de(liste, liste.size(), page, taille)} : le TOTAL
     * valait la taille de la page. Un vendeur de cent cinquante articles en
     * voyait cent, et l'ecran annoncait cent — donc « vous avez tout vu ».
     *
     * <p>C'est le meme defaut que le COUNT du catalogue, qui ignorait le terme
     * de recherche et annoncait des pages vides. Celui-ci va dans l'autre
     * sens : il CACHE ce qui existe, ce qui est pire — le vendeur ne cherche
     * pas ce qu'il croit absent.
     *
     * <p>Pas de clause de visibilite ici, pour la meme raison que
     * {@code parBoutique} : l'appelant a retrouve la boutique par le sujet du
     * jeton, et un vendeur compte SES articles quel que soit leur etat.
     */
    @Query("SELECT COUNT(*) FROM produit WHERE boutique_id = :boutiqueId")
    Mono<Long> compterParBoutique(UUID boutiqueId);

    /**
     * La file de moderation. {@code recent} choisit le sens : plus recents
     * d'abord, ou les plus anciens (l'ordre FIFO historique). Les deux CASE
     * s'excluent — l'un porte created_at, l'autre vaut NULL partout.
     */
    @Query("SELECT * FROM produit WHERE statut_moderation = 'EN_ATTENTE' "
            + "ORDER BY CASE WHEN :recent THEN created_at END DESC, "
            + "         CASE WHEN NOT :recent THEN created_at END ASC "
            + "LIMIT :limite OFFSET :decalage")
    Flux<Produit> aModerer(boolean recent, int limite, int decalage);

    /**
     * Les articles pour l'administration, filtrables par STATUT, par boutique et
     * par recherche. {@code aModerer} ne montre que les EN_ATTENTE ; ici un
     * modérateur peut aussi revoir les APPROUVE et les REJETE — sans quoi un
     * article refusé « disparaît » sans recours.
     *
     * @param statut     le nom de l'enum {@link com.restart.market_service.enums.StatutModeration}, ou {@code null} pour tous
     * @param boutiqueId la boutique, ou {@code null} pour toutes
     * @param motif      le terme de recherche entoure de {@code %}, ou {@code null}
     */
    @Query("SELECT * FROM produit "
            + "WHERE (:statut IS NULL OR statut_moderation = :statut) "
            + "  AND (:boutiqueId IS NULL OR boutique_id = :boutiqueId) "
            + "  AND (:motif IS NULL OR nom ILIKE :motif ESCAPE '\\' "
            + "       OR description ILIKE :motif ESCAPE '\\') "
            + "ORDER BY CASE WHEN :recent THEN created_at END DESC, "
            + "         CASE WHEN NOT :recent THEN created_at END ASC "
            + "LIMIT :limite OFFSET :decalage")
    Flux<Produit> pourAdmin(String statut, UUID boutiqueId, String motif, boolean recent,
                            int limite, int decalage);

    /**
     * Recalcule les agregats d'avis d'un produit.
     *
     * <p>Appelee apres chaque ecriture d'avis approuve. Elle recalcule au lieu
     * d'incrementer : un increment suppose connaitre l'etat precedent, et se
     * desynchronise des qu'un avis est modere apres coup.
     */
    @Modifying
    @Query("""
            UPDATE produit SET
                note_moyenne = COALESCE((SELECT ROUND(AVG(note), 2) FROM avis
                    WHERE produit_id = :produitId AND statut_moderation = 'APPROUVE'), 0),
                nombre_avis = (SELECT COUNT(*) FROM avis
                    WHERE produit_id = :produitId AND statut_moderation = 'APPROUVE'),
                updated_at = CURRENT_TIMESTAMP
            WHERE id = :produitId
            """)
    Mono<Void> reconcilierLesAgregats(UUID produitId);

    /**
     * Propage le pays de la boutique a ses produits.
     *
     * <p>Le pays est denormalise sur le produit pour que l'index du catalogue
     * le couvre. Une boutique qui change de pays doit donc propager — c'est une
     * operation de moderation, pas une mise a jour courante.
     */
    @Query("UPDATE produit SET pays = :pays, updated_at = CURRENT_TIMESTAMP "
            + "WHERE boutique_id = :boutiqueId")
    Mono<Void> propagerLePays(UUID boutiqueId, String pays);

    /** Le nombre d'articles en attente, pour la metrique de file. */
    @Query("SELECT COUNT(*) FROM produit WHERE statut_moderation = 'EN_ATTENTE'")
    Mono<Long> compterAModerer();
}
