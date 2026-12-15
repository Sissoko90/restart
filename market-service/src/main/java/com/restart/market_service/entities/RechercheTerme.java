package com.restart.market_service.entities;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Un terme de recherche et son nombre d'occurrences.
 *
 * <p>Alimente les « mots les plus recherchés » sous la barre de recherche. La
 * mise à jour se fait par UPSERT en SQL ({@code RechercheTermeRepository}), pas
 * par {@code save()} : le terme est une clé posée par l'application, et un
 * {@code save()} se tromperait entre INSERT et UPDATE.
 */
@Table("recherche_terme")
public class RechercheTerme {

    @Id
    @Column("terme")
    private String terme;

    @Column("compteur")
    private Long compteur;

    @Column("mis_a_jour_le")
    private LocalDateTime misAJourLe;

    public String getTerme() {
        return terme;
    }

    public void setTerme(String terme) {
        this.terme = terme;
    }

    public Long getCompteur() {
        return compteur;
    }

    public void setCompteur(Long compteur) {
        this.compteur = compteur;
    }

    public LocalDateTime getMisAJourLe() {
        return misAJourLe;
    }

    public void setMisAJourLe(LocalDateTime misAJourLe) {
        this.misAJourLe = misAJourLe;
    }
}
