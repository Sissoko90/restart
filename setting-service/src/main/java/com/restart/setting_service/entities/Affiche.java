package com.restart.setting_service.entities;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une affiche de l'accueil : la « pub » riche (image + titre) qui defile en
 * tete du site.
 *
 * <p>Plusieurs coexistent : le carrousel fait tourner celles qui sont
 * {@code actif} ET dans leur fenetre ({@code debut}/{@code fin}), triees par
 * {@code ordre}. Meme modele que {@link Banniere}, mais porteuse d'une image et
 * d'un titre/sous-titre plutot que d'un simple message. L'{@code id} est genere
 * par la base.
 */
@Table("affiche")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Affiche {

    @Id
    private UUID id;

    private String titre;

    @Column("sous_titre")
    private String sousTitre;

    private String lien;

    /** Teinte d'affichage : « promo », « info », « warning ». */
    private String ton;

    private Boolean actif;

    private Integer ordre;

    /** Debut de la fenetre d'affichage ; {@code null} = pas de borne de debut. */
    private LocalDateTime debut;

    /** Fin de la fenetre d'affichage ; {@code null} = sans fin. */
    private LocalDateTime fin;

    @Column("image_document_id")
    private String imageDocumentId;

    /** Video de campagne (teaser) : URL optionnelle, a cote de l'image. */
    @Column("video_url")
    private String videoUrl;

    /**
     * Ciblage TRANSVERSE : la categorie du catalogue visee par la campagne
     * ({@code null} = pas de ciblage categorie). Vit dans market-service ; on ne
     * garde ici que l'identifiant, sans cle etrangere.
     */
    @Column("cible_categorie_id")
    private UUID cibleCategorieId;

    /** Ciblage TRANSVERSE : la marque du catalogue visee ({@code null} = aucune). */
    @Column("cible_marque_id")
    private UUID cibleMarqueId;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;
}
