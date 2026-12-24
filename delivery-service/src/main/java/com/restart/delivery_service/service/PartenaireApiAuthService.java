package com.restart.delivery_service.service;

import com.restart.commons.security.SecretComparisonUtil;
import com.restart.delivery_service.entities.Partenaire;
import com.restart.delivery_service.entities.PartenaireApiCredential;
import com.restart.delivery_service.enums.StatutPartenaire;
import com.restart.delivery_service.repository.PartenaireApiCredentialRepository;
import com.restart.delivery_service.repository.PartenaireRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Authentifie le SYSTÈME d'un partenaire derrière {@code /partner/**}, et émet
 * ses identifiants d'API.
 *
 * <h2>Clé publique + secret haché</h2>
 *
 * À l'émission, on tire une clé publique (identifiant, non secret) et un secret
 * CSPRNG ; on ne stocke que le SHA-256 du secret, rendu en clair une seule fois à
 * l'admin qui le transmet au partenaire. À l'authentification, le système présente
 * sa clé + son secret ; on retrouve la clé ACTIVE, on compare le hash à TEMPS
 * CONSTANT, et on résout le partenaire — qui doit être APPROUVÉ, actif et non
 * anonymisé, comme partout dans le portail. Toute étape qui échoue rend un vide :
 * l'appelant traduit en 401 opaque, sans dire laquelle (clé, secret ou dossier).
 *
 * <h2>Pourquoi un secret haché et non une signature HMAC</h2>
 *
 * Le HMAC demanderait de STOCKER le secret de façon récupérable (pour recalculer
 * la signature) ; ce dépôt ne garde que des empreintes (refresh, OTP) et n'a pas
 * de coffre de clés. Le transport est déjà protégé (TLS à la passerelle), et les
 * actions entrantes sont idempotentes/gardées en base : un secret porteur comparé
 * à son hash suffit, sans introduire de secret déchiffrable.
 */
@Service
public class PartenaireApiAuthService {

    private static final String PREFIXE_CLE = "pk_";

    private final PartenaireApiCredentialRepository credentials;
    private final PartenaireRepository partenaires;
    private final SecureRandom aleatoire = new SecureRandom();

    public PartenaireApiAuthService(PartenaireApiCredentialRepository credentials,
                                    PartenaireRepository partenaires) {
        this.credentials = credentials;
        this.partenaires = partenaires;
    }

    /** Le secret en clair, rendu UNE SEULE FOIS à l'émission, avec la clé enregistrée. */
    public record Emission(String secret, PartenaireApiCredential credential) {
    }

    /**
     * Émet une clé pour un partenaire. Le partenaire doit être recevable (sinon
     * {@code empty} → 404 côté admin). Le secret en clair n'est rendu qu'ici.
     */
    public Mono<Emission> emettre(UUID partenaireId, String libelle) {
        return partenaires.findById(partenaireId)
                .filter(this::recevable)
                .flatMap(p -> {
                    String secret = jeton(32);
                    PartenaireApiCredential c = new PartenaireApiCredential();
                    c.setPartenaireId(partenaireId);
                    c.setLibelle(libelle);
                    c.setClePublique(PREFIXE_CLE + jeton(16));
                    c.setSecretHash(empreinte(secret));
                    c.setActif(true);
                    c.preparerAvantEcriture();
                    return credentials.save(c).map(enr -> new Emission(secret, enr));
                });
    }

    /**
     * Authentifie un appel : clé publique + secret présentés → identifiant du
     * partenaire, ou {@code empty} si invalide (clé inconnue/révoquée, secret
     * faux, ou partenaire non recevable). Ne dit jamais laquelle a échoué.
     */
    public Mono<UUID> authentifier(String clePublique, String secret) {
        if (clePublique == null || clePublique.isBlank() || secret == null || secret.isBlank()) {
            return Mono.empty();
        }
        return credentials.findByClePubliqueAndActifTrue(clePublique)
                .filter(c -> SecretComparisonUtil.matches(c.getSecretHash(), empreinte(secret)))
                .flatMap(c -> partenaires.findById(c.getPartenaireId())
                        .filter(this::recevable)
                        .map(Partenaire::getId));
    }

    /** Approuvé, actif et non anonymisé — même règle que le reste du portail. */
    private boolean recevable(Partenaire p) {
        return p.getStatut() == StatutPartenaire.APPROUVE
                && Boolean.TRUE.equals(p.getActif())
                && p.getAnonymiseLe() == null;
    }

    private String jeton(int octets) {
        byte[] buf = new byte[octets];
        aleatoire.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    /** Empreinte SHA-256 hexadécimale (opération CPU, non bloquante). */
    private String empreinte(String valeur) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(valeur.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
