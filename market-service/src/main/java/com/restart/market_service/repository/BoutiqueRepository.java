package com.restart.market_service.repository;

import com.restart.market_service.entities.Boutique;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Les boutiques et leur file de moderation. */
@Repository
public interface BoutiqueRepository extends ReactiveCrudRepository<Boutique, UUID> {

    /**
     * La boutique d'un compte, s'il en a une.
     *
     * <p>C'est l'appel le plus chaud du service : il est fait une fois par
     * requete pour calculer la portee du catalogue. Son resultat est donc mis
     * en cache — voir {@code CacheDeBoutique}.
     */
    Mono<Boutique> findByAuthUserId(String authUserId);

    /** La vitrine publique d'une boutique approuvee. */
    @Query("SELECT * FROM boutique WHERE id = :id AND statut = 'APPROUVEE'")
    Mono<Boutique> parIdentifiantSiApprouvee(UUID id);

    @Query("SELECT * FROM boutique WHERE statut = 'EN_ATTENTE' "
            + "ORDER BY created_at LIMIT :limite OFFSET :decalage")
    Flux<Boutique> aModerer(int limite, int decalage);

    /**
     * La liste d'ADMINISTRATION : tous statuts par defaut, filtrable.
     *
     * <p>Contrairement a {@link #aModerer} (la file des seules EN_ATTENTE) et a
     * {@link #approuvees} (la vitrine publique), celle-ci sert l'ecran de gestion
     * des boutiques : {@code statut} nul = tous ; {@code motif} nul = pas de
     * recherche, sinon un {@code ILIKE} (deja entoure de {@code %} par
     * l'appelant) sur le nom, le RCCM, le NIF et la ville. Recents d'abord.
     *
     * @param statut le nom de l'enum {@link com.restart.market_service.enums.StatutBoutique}, ou {@code null}
     * @param motif  le terme de recherche entoure de {@code %}, ou {@code null}
     */
    @Query("SELECT * FROM boutique "
            + "WHERE (:statut IS NULL OR statut = :statut) "
            + "  AND (:motif IS NULL OR nom ILIKE :motif ESCAPE '\\' "
            + "       OR rccm ILIKE :motif ESCAPE '\\' "
            + "       OR nif ILIKE :motif ESCAPE '\\' "
            + "       OR ville ILIKE :motif ESCAPE '\\') "
            // Un seul tri, dans un sens ou l'autre, selon `:recent`. Les deux CASE
            // s'excluent : l'un porte created_at, l'autre vaut NULL pour toutes les
            // lignes (donc sans effet sur l'ordre). Recents d'abord par defaut.
            + "ORDER BY CASE WHEN :recent THEN created_at END DESC, "
            + "         CASE WHEN NOT :recent THEN created_at END ASC "
            + "LIMIT :limite OFFSET :decalage")
    Flux<Boutique> pourAdmin(String statut, String motif, boolean recent, int limite, int decalage);

    /**
     * La liste publique des boutiques approuvees, de la plus recente a la plus
     * ancienne. Meme critere que {@link #parIdentifiantSiApprouvee(UUID)} : une
     * boutique n'est visible d'un visiteur que si elle est APPROUVEE. On ne
     * filtre que sur le statut de la BOUTIQUE, jamais sur la visibilite d'un
     * produit — cette regle-la vit dans {@code PorteeDuCatalogue}.
     */
    @Query("SELECT * FROM boutique WHERE statut = 'APPROUVEE' "
            + "ORDER BY created_at DESC LIMIT :limite OFFSET :decalage")
    Flux<Boutique> approuvees(int limite, int decalage);

    /** Le nombre de boutiques approuvees, pour paginer la liste publique. */
    @Query("SELECT COUNT(*) FROM boutique WHERE statut = 'APPROUVEE'")
    Mono<Long> compterApprouvees();

    /**
     * Les boutiques declarant le meme RCCM.
     *
     * <p>Le RCCM n'est pas unique en base : la contrainte appartient a
     * l'organisme qui le delivre, et l'imposer ici refuserait une saisie
     * legitime sur la faute de frappe d'autrui. C'est la MODERATION qui tranche,
     * et cette requete est ce qu'elle regarde.
     */
    @Query("SELECT * FROM boutique WHERE rccm = :rccm AND id <> :exclue")
    Flux<Boutique> memeRccm(String rccm, UUID exclue);

    /** Le nombre de boutiques en attente, pour la metrique de file. */
    @Query("SELECT COUNT(*) FROM boutique WHERE statut = 'EN_ATTENTE'")
    Mono<Long> compterAModerer();
}
