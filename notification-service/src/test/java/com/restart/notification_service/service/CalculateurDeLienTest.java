package com.restart.notification_service.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le lien d'une notification est calcule au serveur, une seule fois, depuis son
 * modele. Ce test fige la correspondance : un renommage de route frontend qui
 * ne serait pas reporte ici casserait un clic sans rien faire echouer ailleurs.
 */
@DisplayName("CalculateurDeLien - ou mene un clic")
class CalculateurDeLienTest {

    @Test
    @DisplayName("les modeles de securite mènent à la page sécurité du compte")
    void securite() {
        assertThat(CalculateurDeLien.lienPour("securite.nouvelle-connexion", Map.of()))
                .isEqualTo("/compte/securite");
        assertThat(CalculateurDeLien.lienPour("securite.mot-de-passe-modifie", Map.of()))
                .isEqualTo("/compte/securite");
    }

    @Test
    @DisplayName("une décision de BOUTIQUE mène au suivi du dossier dans Mon SanKadi")
    void decisionBoutique() {
        // Le hub du suivi est accessible même NON approuvé ; l'espace vendeur, lui,
        // est réservé à une boutique approuvée. La notif de décision de boutique
        // doit donc mener au suivi, pas à l'espace vendeur.
        assertThat(CalculateurDeLien.lienPour("market.boutique-decision", Map.of()))
                .isEqualTo("/compte/ma-boutique");
    }

    @Test
    @DisplayName("une décision d'ARTICLE mène à l'espace vendeur")
    void decisionProduit() {
        // Qui a des articles a forcément une boutique approuvée.
        assertThat(CalculateurDeLien.lienPour("market.produit-decision", Map.of()))
                .isEqualTo("/vendeur");
    }

    @Test
    @DisplayName("quotas et exploitation mènent à l'administration")
    void administration() {
        assertThat(CalculateurDeLien.lienPour("quota.seuil-atteint", Map.of()))
                .isEqualTo("/administration");
        assertThat(CalculateurDeLien.lienPour("exploitation.connexion-admin", Map.of()))
                .isEqualTo("/administration");
    }

    @Test
    @DisplayName("bienvenue mène au compte")
    void compte() {
        assertThat(CalculateurDeLien.lienPour("compte.bienvenue", Map.of())).isEqualTo("/compte");
    }

    @Test
    @DisplayName("un modèle sans écran dédié, ou absent, ne donne aucun lien (non cliquable)")
    void sansDestination() {
        assertThat(CalculateurDeLien.lienPour("projet.cree", Map.of())).isNull();
        assertThat(CalculateurDeLien.lienPour("modele.inconnu", Map.of())).isNull();
        assertThat(CalculateurDeLien.lienPour(null, Map.of())).isNull();
        assertThat(CalculateurDeLien.lienPour("", Map.of())).isNull();
    }
}
