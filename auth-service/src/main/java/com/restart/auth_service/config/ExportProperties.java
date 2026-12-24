package com.restart.auth_service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Les services sources de l'export, lus depuis la configuration.
 *
 * <p><b>Pourquoi piloter par configuration plutôt que coder la liste.</b>
 * L'orchestrateur ne connaît pas les services par leur nom dans son code : il
 * parcourt cette liste et appelle, pour chacun, {@code GET /internal/export/
 * {subjectId}}. Ajouter un service à l'export (phase suivante) est alors une
 * ligne de configuration plus un endpoint dans ce service — jamais une
 * modification de l'orchestrateur.
 *
 * <p>Chaque source porte son URL de base. C'est volontairement explicite et
 * autoportant : l'orchestrateur n'a pas à deviner, par convention de nommage,
 * où joindre {@code user-service}.
 */
@Component
@ConfigurationProperties(prefix = "export")
public class ExportProperties {

    /** Les services dont les données composent l'archive. */
    private List<Source> sources = new ArrayList<>();

    public List<Source> getSources() {
        return sources;
    }

    public void setSources(List<Source> sources) {
        this.sources = sources;
    }

    /** Un service source : son nom (clé dans l'archive) et son URL de base. */
    public static class Source {
        private String name;
        private String url;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }
    }
}
