package com.restart.auth_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Client OAuth2 « machine à machine » (flot {@code client_credentials}).
 *
 * <p>Un client est un <b>système</b>, pas une personne : il s'authentifie par
 * un identifiant et un secret, et reçoit un jeton d'accès portant ses scopes.
 *
 * <p>Le secret n'est jamais conservé en clair : {@link #clientSecretHash} porte
 * son empreinte BCrypt, comparée par {@code IMotDePasseService.correspond}.
 *
 * <p>{@link #scopes} énumère, séparés par une espace, les scopes que ce client
 * <b>peut</b> demander. C'est la borne haute : la délivrance n'accorde jamais
 * au-delà.
 */
@Getter
@Setter
@Table("oauth_client")
public class OAuthClient extends BaseEntity {

    @Column("client_id")
    private String clientId;

    @Column("client_secret_hash")
    private String clientSecretHash;

    @Column("nom")
    private String nom;

    /** Scopes autorisés, séparés par une espace (convention OAuth2). */
    @Column("scopes")
    private String scopes;

    @Column("actif")
    private boolean actif;
}
