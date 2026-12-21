package com.restart.setting_service.export;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restart.setting_service.repositories.UserSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Rassemble les préférences de la personne détenues par setting-service.
 *
 * <p>Inclut, sans traitement particulier, les consentements par canal
 * ({@code notifications.canal.*}) et par finalité ({@code
 * consentement.finalite.*}) : ce sont de simples lignes {@code user_setting}.
 * L'export rend la carte complète clé → valeur.
 */
@Service
@RequiredArgsConstructor
public class SettingExportService {

    private final UserSettingRepository parametres;
    private final ObjectMapper mapper;

    public Mono<JsonNode> exporter(String userId) {
        return parametres.findByUserId(userId)
                .collectList()
                .map(lignes -> {
                    ObjectNode carte = mapper.createObjectNode();
                    lignes.forEach(s -> carte.put(s.getSettingKey(), s.getSettingValue()));
                    ObjectNode racine = mapper.createObjectNode();
                    racine.set("parametres", carte);
                    return racine;
                });
    }
}
