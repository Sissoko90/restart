package com.restart.gateway_service.routing;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Les routes PRODUIT, injectees dans CheminCible depuis la config.
 *
 * <h2>Ce que ce test protege</h2>
 *
 * La base (restart-platform) ne nomme aucun projet. Un service metier (place de
 * marche, commandes, ou le service d'un autre projet) est ajoute par
 * configuration via {@link CheminCible#enregistrerRoutesProduit(Map)}, et doit
 * alors etre resolu PARTOUT ou la base lit CheminCible : routage, signature
 * HMAC, mode maintenance.
 *
 * <p>Le point delicat est l'ORDRE : un {@code /api/v1/admin/<produit>} doit
 * partir vers son service, jamais etre capture par le {@code /api/v1/admin}
 * general d'interface-service. Ce test fige cette garantie.
 *
 * <p>{@code enregistrerRoutesProduit} ecrit un etat statique partage ; chaque
 * test le remet a vide ensuite, pour ne pas fausser les autres suites de ce
 * module (notamment {@code RoutageCoherentTest}, qui exige l'accord entre
 * CheminCible et le routeur sur la base seule).
 */
@DisplayName("CheminCible : routes produit chargees par configuration")
class CheminCibleProduitTest {

    @AfterEach
    void viderLesRoutesProduit() {
        CheminCible.enregistrerRoutesProduit(Map.of());
    }

    @Test
    @DisplayName("sans enregistrement, la base ignore les prefixes produit")
    void baseAgnostique() {
        assertThat(CheminCible.serviceCible("/api/v1/market/produits"))
                .withFailMessage("la base ne doit connaitre aucun service produit")
                .isNull();
    }

    @Test
    @DisplayName("un prefixe produit enregistre est resolu vers son service")
    void prefixeProduitResolu() {
        CheminCible.enregistrerRoutesProduit(Map.of("/api/v1/market", "market-service"));

        assertThat(CheminCible.serviceCible("/api/v1/market/produits")).isEqualTo("market-service");
        assertThat(CheminCible.serviceCible("/api/v1/market")).isEqualTo("market-service");
        // Segment entier : /api/v1/marketing ne doit PAS correspondre a /api/v1/market.
        assertThat(CheminCible.serviceCible("/api/v1/marketing")).isNull();
    }

    @Test
    @DisplayName("un /api/v1/admin/<produit> part vers son service, pas vers le /admin general")
    void adminProduitAvantAdminGeneral() {
        Map<String, String> routes = new LinkedHashMap<>();
        routes.put("/api/v1/admin/market", "market-service");
        routes.put("/api/v1/market", "market-service");
        CheminCible.enregistrerRoutesProduit(routes);

        assertThat(CheminCible.serviceCible("/api/v1/admin/market/moderation"))
                .withFailMessage("la moderation produit doit aller vers son service, pas interface-service")
                .isEqualTo("market-service");
        // Un autre /admin non produit reste au general (interface-service).
        assertThat(CheminCible.serviceCible("/api/v1/admin/quelque-chose"))
                .isEqualTo("interface-service");
    }

    @Test
    @DisplayName("servicesParPrefixe expose base + produit + /api/v1/admin EN DERNIER")
    void ordreDeLaTable() {
        CheminCible.enregistrerRoutesProduit(Map.of("/api/v1/market", "market-service"));

        Map<String, String> table = CheminCible.servicesParPrefixe();

        assertThat(table).containsEntry("/api/v1/market", "market-service");
        assertThat(table).containsEntry("/api/v1/users", "user-service");
        // /api/v1/admin general present et EN DERNIER (sa position garantit que
        // tous les prefixes plus specifiques, base comme produit, le precedent).
        assertThat(table).containsEntry("/api/v1/admin", "interface-service");
        assertThat(new java.util.ArrayList<>(table.keySet()))
                .withFailMessage("/api/v1/admin general doit etre le dernier prefixe")
                .element(table.size() - 1)
                .isEqualTo("/api/v1/admin");
    }
}
