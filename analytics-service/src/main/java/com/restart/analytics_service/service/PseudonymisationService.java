package com.restart.analytics_service.service;

import com.restart.commons.security.HMACSignatureUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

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

    /** Longueur minimale exigee : un secret trop court serait brute-forcable. */
    private static final int LONGUEUR_MIN = 16;

    private final HMACSignatureUtil hmac;
    private final String secret;

    public PseudonymisationService(
            HMACSignatureUtil hmac,
            @Value("${analytics.pseudonymisation.secret:}") String secret) {
        this.hmac = hmac;
        this.secret = secret == null ? "" : secret.trim();
        exigerUnSecretSolide(this.secret);
    }

    /**
     * Refuse de demarrer sans secret SOLIDE (fail-closed).
     *
     * <p>Le pseudonyme est tout ce qui protege l'identite du sujet : un HMAC sous
     * secret vide, trop court, ou laisse a une valeur « a changer » rendrait les
     * pseudonymes rejouables par quiconque (dictionnaire d'identifiants). On
     * journalisait seulement, avant — un avertissement qu'un deploiement presse
     * ignore. On REFUSE desormais : mieux vaut un service qui ne demarre pas qu'un
     * service qui pseudonymise pour de faux. La prod DOIT fournir
     * {@code ANALYTICS_PSEUDO_SECRET} ; le defaut dev est un secret local concret,
     * jamais un marqueur de remplacement.
     */
    private static void exigerUnSecretSolide(String secret) {
        if (secret.length() < LONGUEUR_MIN) {
            throw new IllegalStateException(
                    "analytics.pseudonymisation.secret absent ou trop court (< " + LONGUEUR_MIN
                    + " caracteres) : refus de demarrer. Renseigner ANALYTICS_PSEUDO_SECRET.");
        }
        String minuscule = secret.toLowerCase(java.util.Locale.ROOT);
        // « dev-analytics-pseudo-7b3c9f1e2a » a ete committe un temps comme defaut
        // dev : il est donc PUBLIC (historique git). On l'interdit explicitement
        // pour qu'il ne puisse jamais servir de vrai secret, ou qu'il soit reutilise.
        for (String marqueur : List.of("changer", "change-me", "changeme", "placeholder",
                "a-definir", "todo", "xxxx", "dev-analytics-pseudo-7b3c9f1e2a")) {
            if (minuscule.contains(marqueur)) {
                throw new IllegalStateException(
                        "analytics.pseudonymisation.secret est un marqueur de remplacement « "
                        + marqueur + " » : refus de demarrer. Fournir un vrai secret via "
                        + "ANALYTICS_PSEUDO_SECRET.");
            }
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
