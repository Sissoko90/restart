package com.restart.delivery_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Un identifiant d'API d'un partenaire : la clé par laquelle SON système
 * s'authentifie auprès de delivery (intégration machine-à-machine).
 *
 * <h2>Une clé publique, un secret haché</h2>
 *
 * {@code clePublique} identifie la ligne (elle circule à chaque appel, elle n'est
 * pas secrète). {@code secretHash} est le SHA-256 du secret, jamais le secret :
 * on le compare à temps constant au secret présenté. Le secret en clair n'existe
 * qu'au moment de l'émission, rendu une seule fois ; delivery ne peut pas le
 * relire. Même discipline que les refresh/OTP de ce dépôt.
 *
 * <h2>Révocable, et plusieurs par partenaire</h2>
 *
 * {@code actif}/{@code revoqueLe} permettent de couper une clé compromise sans
 * toucher au dossier du partenaire. Plusieurs clés peuvent coexister (rotation
 * sans coupure) : l'authentification ne retient que les actives.
 */
@Table("partenaire_api_credential")
public class PartenaireApiCredential extends BaseEntity {

    @Column("partenaire_id")
    private UUID partenaireId;

    private String libelle;

    @Column("cle_publique")
    private String clePublique;

    @Column("secret_hash")
    private String secretHash;

    private Boolean actif = true;

    @Column("revoque_le")
    private LocalDateTime revoqueLe;

    public UUID getPartenaireId() {return partenaireId;}

    public void setPartenaireId(UUID partenaireId) {this.partenaireId = partenaireId;}

    public String getLibelle() {return libelle;}

    public void setLibelle(String libelle) {this.libelle = libelle;}

    public String getClePublique() {return clePublique;}

    public void setClePublique(String clePublique) {this.clePublique = clePublique;}

    public String getSecretHash() {return secretHash;}

    public void setSecretHash(String secretHash) {this.secretHash = secretHash;}

    public Boolean getActif() {return actif;}

    public void setActif(Boolean actif) {this.actif = actif;}

    public LocalDateTime getRevoqueLe() {return revoqueLe;}

    public void setRevoqueLe(LocalDateTime revoqueLe) {this.revoqueLe = revoqueLe;}
}
