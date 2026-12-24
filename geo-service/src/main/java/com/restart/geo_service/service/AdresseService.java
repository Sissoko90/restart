package com.restart.geo_service.service;

import com.restart.geo_service.dto.request.AdresseRequest;
import com.restart.geo_service.dto.response.AdresseAutoriteResponse;
import com.restart.geo_service.dto.response.AdresseResponse;
import com.restart.geo_service.entities.Adresse;
import com.restart.geo_service.entities.PaysNiveau;
import com.restart.geo_service.exception.RefusExplique;
import com.restart.geo_service.repository.AdresseRepository;
import com.restart.geo_service.repository.PaysNiveauRepository;
import com.restart.geo_service.repository.PaysRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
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
        String code = normaliser(req.paysCode());
        Map<String, String> valeurs = valeursDe(req);
        boolean defaut = Boolean.TRUE.equals(req.parDefaut());

        return validerPaysEtNiveaux(code, valeurs).then(Mono.defer(() -> {
            Adresse a = new Adresse();
            appliquer(a, authUserId, code, valeurs, req);
            a.prepareForSave();
            // Invariant « un seul défaut » : on retire d'abord le drapeau des
            // autres adresses, sinon un carnet finirait avec plusieurs défauts.
            Mono<Long> pre = defaut ? adresses.retirerLesDefauts(authUserId) : Mono.just(0L);
            return pre.then(adresses.save(a));
        })).map(this::versReponse);
    }

    public Mono<List<AdresseResponse>> lister(String authUserId) {
        return adresses.findByAuthUserIdOrderByCreatedAtDesc(authUserId)
                .map(this::versReponse)
                .collectList();
    }

    /**
     * L'adresse de l'appelant comme SOURCE DE VÉRITÉ du calcul de livraison
     * (appel interne d'order-service). 404 si elle n'est pas à lui — on ne tarife
     * jamais sur l'adresse d'autrui. Ne renvoie que pays + point GPS + niveaux.
     */
    public Mono<AdresseAutoriteResponse> pourAutorite(String authUserId, String id) {
        return adresses.findByIdAndAuthUserId(id, authUserId)
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Adresse introuvable")))
                .map(a -> new AdresseAutoriteResponse(a.getPaysCode(), a.getLatitude(),
                        a.getLongitude(), lireJson(a.getNiveaux())));
    }

    /** Remplace une adresse existante de l'appelant (404 si elle n'est pas à lui). */
    public Mono<AdresseResponse> modifier(String authUserId, String id, AdresseRequest req) {
        String code = normaliser(req.paysCode());
        Map<String, String> valeurs = valeursDe(req);
        boolean defaut = Boolean.TRUE.equals(req.parDefaut());

        return adresses.findByIdAndAuthUserId(id, authUserId)
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Adresse introuvable")))
                .flatMap(a -> validerPaysEtNiveaux(code, valeurs).then(Mono.defer(() -> {
                    appliquer(a, authUserId, code, valeurs, req);
                    a.prepareForSave();
                    Mono<Long> pre = defaut ? adresses.retirerLesDefauts(authUserId) : Mono.just(0L);
                    return pre.then(adresses.save(a));
                })))
                .map(this::versReponse);
    }

    /** Fait de cette adresse l'unique adresse par défaut de l'appelant. */
    public Mono<AdresseResponse> definirParDefaut(String authUserId, String id) {
        return adresses.findByIdAndAuthUserId(id, authUserId)
                .switchIfEmpty(Mono.error(RefusExplique.introuvable("Adresse introuvable")))
                .flatMap(a -> adresses.retirerLesDefauts(authUserId).then(Mono.defer(() -> {
                    a.setParDefaut(true);
                    a.prepareForSave();
                    return adresses.save(a);
                })))
                .map(this::versReponse);
    }

    /** Supprime une adresse de l'appelant (404 si elle n'est pas à lui). */
    public Mono<Void> supprimer(String authUserId, String id) {
        return adresses.supprimerPourProprietaire(id, authUserId)
                .flatMap(n -> n == 0
                        ? Mono.error(RefusExplique.introuvable("Adresse introuvable"))
                        : Mono.empty());
    }

    /**
     * Validation DATA-DRIVEN partagée par création et modification : le pays doit
     * être ouvert et chaque niveau obligatoire renseigné, d'après la config du pays.
     */
    private Mono<Void> validerPaysEtNiveaux(String code, Map<String, String> valeurs) {
        return pays.findById(code)
                .switchIfEmpty(Mono.error(RefusExplique.demandeInvalide("Pays inconnu")))
                .flatMap(p -> Boolean.TRUE.equals(p.getActif())
                        ? niveaux.findByPaysCodeOrderByPosition(code).collectList()
                        : Mono.error(RefusExplique.demandeInvalide("Ce pays n'est pas ouvert")))
                .flatMap(liste -> {
                    String manquant = premierObligatoireManquant(liste, valeurs);
                    if (manquant != null) {
                        return Mono.<Void>error(
                                RefusExplique.demandeInvalide("Niveau obligatoire manquant : " + manquant));
                    }
                    return Mono.empty();
                });
    }

    private void appliquer(Adresse a, String authUserId, String code,
                           Map<String, String> valeurs, AdresseRequest req) {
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
    }

    private String normaliser(String code) {
        return code == null ? "" : code.trim().toUpperCase();
    }

    private Map<String, String> valeursDe(AdresseRequest req) {
        return req.niveaux() == null ? Map.of() : req.niveaux();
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
