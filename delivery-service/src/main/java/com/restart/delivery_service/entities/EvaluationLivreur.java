package com.restart.delivery_service.entities;

import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * La note qu'un client pose sur le livreur de SA course, une fois reçue.
 *
 * <p>Quatre critères (1 à 5) : propreté, satisfaction de la livraison, respect du
 * délai, habillement ; {@code noteGlobale} est leur moyenne, figée à l'écriture
 * pour que le classement et l'affichage n'aient pas à la recalculer. Une seule
 * évaluation par livraison (unicité {@code delivery_id}) — le client note la
 * course qu'il a reçue, pas le livreur en général.
 *
 * <p>Identifiant produit par la base : voir {@link BaseEntity} (ne jamais poser
 * {@code setId} avant écriture).
 */
@Table("evaluation_livreur")
public class EvaluationLivreur extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    @Column("livreur_id")
    private UUID livreurId;

    /** Le client qui note (sujet du jeton). Jamais exposé dans les avis publics. */
    @Column("auth_user_id")
    private String authUserId;

    @Column("note_proprete")
    private int noteProprete;

    @Column("note_satisfaction")
    private int noteSatisfaction;

    @Column("note_delai")
    private int noteDelai;

    @Column("note_habillement")
    private int noteHabillement;

    @Column("note_globale")
    private BigDecimal noteGlobale;

    private String commentaire;

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public void setDeliveryId(UUID deliveryId) {
        this.deliveryId = deliveryId;
    }

    public UUID getLivreurId() {
        return livreurId;
    }

    public void setLivreurId(UUID livreurId) {
        this.livreurId = livreurId;
    }

    public String getAuthUserId() {
        return authUserId;
    }

    public void setAuthUserId(String authUserId) {
        this.authUserId = authUserId;
    }

    public int getNoteProprete() {
        return noteProprete;
    }

    public void setNoteProprete(int noteProprete) {
        this.noteProprete = noteProprete;
    }

    public int getNoteSatisfaction() {
        return noteSatisfaction;
    }

    public void setNoteSatisfaction(int noteSatisfaction) {
        this.noteSatisfaction = noteSatisfaction;
    }

    public int getNoteDelai() {
        return noteDelai;
    }

    public void setNoteDelai(int noteDelai) {
        this.noteDelai = noteDelai;
    }

    public int getNoteHabillement() {
        return noteHabillement;
    }

    public void setNoteHabillement(int noteHabillement) {
        this.noteHabillement = noteHabillement;
    }

    public BigDecimal getNoteGlobale() {
        return noteGlobale;
    }

    public void setNoteGlobale(BigDecimal noteGlobale) {
        this.noteGlobale = noteGlobale;
    }

    public String getCommentaire() {
        return commentaire;
    }

    public void setCommentaire(String commentaire) {
        this.commentaire = commentaire;
    }
}
