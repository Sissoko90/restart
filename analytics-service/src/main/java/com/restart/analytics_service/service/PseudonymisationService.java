package com.restart.analytics_service.service;

import com.restart.commons.security.HMACSignatureUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Transforme un identifiant de compte (authUserId) en pseudonyme STABLE et NON
 * reversible : HMAC-SHA256(authUserId) sous un secret de service.
 *
 * <h2>Pourquoi un HMAC et non un simple hachage</h2>
 *
 * Un {@code SHA-256} nu d'un identifiant serait rejouable par quiconque connait
 * l'identifiant (dictionnaire). Le secret rend le pseudonyme calculable par le
 * seul service, tout en restant deterministe — c'est ce determinisme qui permet,
 * a l'effacement comme a l'export RGPD, de RETROUVER les lignes d'un sujet a
 * partir de son identifiant, sans jamais stocker l'identifiant en clair.
 *
 * <p>Purement en memoire (aucune I/O) : sans danger sur le chemin requete.
 * Reutilise {@link HMACSignatureUtil} (HMAC-SHA256 Base64), fourni par
 * platform-commons.
 */
@Service
@Slf4j
public class PseudonymisationService {

    private final HMACSignatureUtil hmac;
    private final String secret;

    public PseudonymisationService(
            HMACSignatureUtil hmac,
            @Value("${analytics.pseudonymisation.secret:}") String secret) {
        this.hmac = hmac;
        this.secret = secret == null ? "" : secret;
        if (this.secret.isBlank()) {
            log.error("analytics.pseudonymisation.secret absent : les pseudonymes ne "
                    + "seront pas proteges. Renseigner ANALYTICS_PSEUDO_SECRET.");
        }
    }

    /**
     * @param authUserId l'identifiant du compte (sujet du JWT)
     * @return le pseudonyme stable, ou {@code null} si l'identifiant est absent
     *         (evenement anonyme differe)
     */
    public String pseudonymiser(String authUserId) {
        if (authUserId == null || authUserId.isBlank()) {
            return null;
        }
        return hmac.generateSignature(secret, authUserId);
    }
}
