package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.StatutInvitation;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une invitation de livreur émise par un partenaire.
 *
 * <h2>Pourquoi une invitation plutôt qu'une liaison directe</h2>
 *
 * Un {@code livreur} EST un compte auth ({@code auth_user_id} unique). Laisser un
 * partenaire lier un {@code authUserId} arbitraire depuis le corps d'une requête
 * permettrait d'associer — voire de squatter — le compte d'un tiers sans son
 * consentement. L'invitation renverse la charge : le partenaire décrit QUI il
 * veut (un contact qu'il connaît) et prépare les paramètres d'exploitation ; le
 * {@code livreur} n'est créé qu'au moment où l'invité ACCEPTE, authentifié, et
 * c'est SON propre {@code sub} qui devient le compte rattaché.
 *
 * <h2>Le jeton n'existe en clair qu'en transit</h2>
 *
 * On ne stocke que l'empreinte SHA-256 du jeton ({@code tokenHash}) — jamais le
 * jeton lui-même, remis une seule fois au partenaire. Même principe que l'OTP de
 * remise. L'acceptation est à USAGE UNIQUE : un UPDATE gardé sur
 * {@code statut = 'EN_ATTENTE'} et l'échéance tranche deux acceptations
 * concurrentes.
 */
@Getter
@Setter
@Table("invitation_livreur")
public class InvitationLivreur extends BaseEntity {

    @Column("partenaire_id")
    private UUID partenaireId;

    private String nom;

    private String telephone;

    private String email;

    @Column("zone_base_id")
    private UUID zoneBaseId;

    @Column("capacite_max")
    private Integer capaciteMax;

    @Column("vehicule_id")
    private UUID vehiculeId;

    // Pièces jointes par le partenaire (documentId media-service), portées au
    // livreur à l'acceptation. Les numéros de certification restent fixés par l'admin.
    @Column("piece_identite_ref")
    private String pieceIdentiteRef;

    @Column("permis_ref")
    private String permisRef;

    @Column("photo_profil_ref")
    private String photoProfilRef;

    /** Empreinte SHA-256 (hex) du jeton remis à l'invité. Jamais le jeton en clair. */
    @Column("token_hash")
    private String tokenHash;

    @Column("statut")
    private StatutInvitation statut = StatutInvitation.EN_ATTENTE;

    @Column("expire_le")
    private LocalDateTime expireLe;

    /** Compte (sub) de l'invité qui a accepté ; nul tant que l'invitation est ouverte. */
    @Column("accepte_par")
    private String acceptePar;

    @Column("accepte_le")
    private LocalDateTime accepteLe;
}
