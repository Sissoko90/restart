package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.AdresseRequest;
import com.restart.geo_service.dto.response.AdresseResponse;
import com.restart.geo_service.entities.Adresse;
import com.restart.geo_service.entities.PaysNiveau;
import com.restart.geo_service.repository.AdresseRepository;
import com.restart.geo_service.repository.PaysNiveauRepository;
import com.restart.geo_service.repository.PaysRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/**
 * Adresses d'un utilisateur. La validation est DATA-DRIVEN : un pays doit être
 * ouvert (actif) et chaque niveau marqué obligatoire doit être renseigné —
 * d'après la configuration du pays, jamais d'après une règle codée en dur.
 */
@Service
@RequiredArgsConstructor
public class AdresseService {

    private final AdresseRepository adresses;
    private final PaysRepository pays;
    private final PaysNiveauRepository niveaux;
    private final ObjectMapper mapper;

    public Mono<AdresseResponse> creer(String authUserId, AdresseRequest req) {
        String code = req.paysCode() == null ? "" : req.paysCode().trim().toUpperCase();
        Map<String, String> valeurs = req.niveaux() == null ? Map.of() : req.niveaux();

        return pays.findById(code)
                .switchIfEmpty(Mono.error(new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Pays inconnu")))
                .flatMap(p -> {
                    if (!Boolean.TRUE.equals(p.getActif())) {
                        return Mono.error(new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Ce pays n'est pas ouvert"));
                    }
                    return niveaux.findByPaysCodeOrderByPosition(code).collectList();
                })
                .flatMap(niveauxPays -> {
                    String manquant = premierObligatoireManquant(niveauxPays, valeurs);
                    if (manquant != null) {
                        return Mono.error(new ResponseStatusException(
                                HttpStatus.BAD_REQUEST, "Niveau obligatoire manquant : " + manquant));
                    }
                    Adresse a = new Adresse();
                    a.setAuthUserId(authUserId);
                    a.setPaysCode(code);
                    a.setNiveaux(ecrireJson(valeurs));
                    a.setLigne(req.ligne());
                    a.setRepere(req.repere());
                    a.setLatitude(req.latitude());
                    a.setLongitude(req.longitude());
                    a.setDestinataire(req.destinataire());
                    a.setTelephone(req.telephone());
                    a.setParDefaut(Boolean.TRUE.equals(req.parDefaut()));
                    a.prepareForSave();
                    return adresses.save(a);
                })
                .map(this::versReponse);
    }

    public Mono<List<AdresseResponse>> lister(String authUserId) {
        return adresses.findByAuthUserIdOrderByCreatedAtDesc(authUserId)
                .map(this::versReponse)
                .collectList();
    }

    /** @return le libellé du premier niveau obligatoire non renseigné, ou null si tout est là. */
    private String premierObligatoireManquant(List<PaysNiveau> niveauxPays, Map<String, String> valeurs) {
        for (PaysNiveau n : niveauxPays) {
            if (Boolean.TRUE.equals(n.getObligatoire())) {
                String v = valeurs.get(String.valueOf(n.getPosition()));
                if (v == null || v.isBlank()) {
                    return n.getLibelle();
                }
            }
        }
        return null;
    }

    private AdresseResponse versReponse(Adresse a) {
        return new AdresseResponse(a.getId(), a.getPaysCode(), lireJson(a.getNiveaux()),
                a.getLigne(), a.getRepere(), a.getLatitude(), a.getLongitude(),
                a.getDestinataire(), a.getTelephone(),
                Boolean.TRUE.equals(a.getParDefaut()), a.getCreatedAt());
    }

    private String ecrireJson(Map<String, String> m) {
        return mapper.writeValueAsString(m);
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> lireJson(String s) {
        if (s == null || s.isBlank()) {
            return Map.of();
        }
        return mapper.readValue(s, Map.class);
    }
}
