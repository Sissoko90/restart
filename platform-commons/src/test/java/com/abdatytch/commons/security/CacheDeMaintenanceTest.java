package com.abdatytch.commons.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le format du cache de maintenance, partage entre security-service (ecriture)
 * et le gateway (lecture). Ce que cette suite protege : les deux cotes se lisent
 * au caractere pres, sinon le gateway rend un message tronque pendant une
 * coupure — ce qu'un client lit comme une panne.
 */
@DisplayName("CacheDeMaintenance — le contrat producteur/consommateur")
class CacheDeMaintenanceTest {

    @Test
    @DisplayName("une valeur « service entier » n'est pas lue comme des regles")
    void serviceEntierN_estPasDesRegles() {
        String valeur = CacheDeMaintenance.encoderService("Auth en travaux", "");
        assertThat(CacheDeMaintenance.estRegles(valeur)).isFalse();
        assertThat(CacheDeMaintenance.decoderService(valeur))
                .containsExactly("Auth en travaux", "");
    }

    @Test
    @DisplayName("l'echeance est conservee, et le message peut contenir des espaces et deux-points")
    void serviceAvecEcheance() {
        String valeur = CacheDeMaintenance.encoderService(
                "Retour prevu a 14:00", "2026-12-04T14:00:00Z");
        assertThat(CacheDeMaintenance.decoderService(valeur))
                .containsExactly("Retour prevu a 14:00", "2026-12-04T14:00:00Z");
    }

    @Test
    @DisplayName("une valeur « regles » est reconnue par son marqueur et se relit a l'identique")
    void reglesRoundTrip() {
        List<RegleDeMaintenance> regles = List.of(
                new RegleDeMaintenance("POST", "/market/produits", "Depot suspendu", ""),
                new RegleDeMaintenance("*", "/orders/{id}", "Annulation suspendue",
                        "2026-12-04T18:00:00Z"));

        String valeur = CacheDeMaintenance.encoderRegles(regles);

        assertThat(CacheDeMaintenance.estRegles(valeur)).isTrue();
        assertThat(CacheDeMaintenance.decoderRegles(valeur))
                .containsExactlyElementsOf(regles);
    }

    @Test
    @DisplayName("une regle couvre la bonne methode, « * » couvrant tout")
    void couvertureDeMethode() {
        RegleDeMaintenance post = new RegleDeMaintenance("POST", "/x", "m", "");
        assertThat(post.couvreLaMethode("POST")).isTrue();
        assertThat(post.couvreLaMethode("post")).isTrue();
        assertThat(post.couvreLaMethode("GET")).isFalse();

        RegleDeMaintenance toutes = new RegleDeMaintenance("*", "/x", "m", "");
        assertThat(toutes.couvreLaMethode("GET")).isTrue();
        assertThat(toutes.couvreLaMethode("DELETE")).isTrue();
    }

    @Test
    @DisplayName("un decodage « regles » sur une valeur service rend une liste vide, sans lever")
    void formesDistinctes() {
        String service = CacheDeMaintenance.encoderService("m", "");
        assertThat(CacheDeMaintenance.decoderRegles(service)).isEmpty();
    }
}
