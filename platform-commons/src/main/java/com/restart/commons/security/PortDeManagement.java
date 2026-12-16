package com.restart.commons.security;

import java.net.InetSocketAddress;

import org.springframework.web.server.ServerWebExchange;

/**
 * Reconnaît une requête reçue sur le PORT DE MANAGEMENT (181xx).
 *
 * <p>Ce port sert l'actuator (health, prometheus…) ; il est <b>isolé réseau</b>
 * (pare-feu en production, hôte-seul en dev) et <b>non routé par la
 * passerelle</b>. Les filtres d'accès des services y laissent donc passer sans
 * exiger la signature HMAC de passerelle : le collecteur Prometheus et Consul
 * scrutent en direct. La chaîne Security du port reste, elle, en vigueur (elle
 * ne permet que health/info/prometheus ; le reste exige un rôle).
 *
 * <p>La reconnaissance se fait sur le port <b>réellement lié</b> de l'adresse
 * locale de l'échange — jamais sur un en-tête, qu'un appelant pourrait forger.
 */
public final class PortDeManagement {

    private PortDeManagement() {
    }

    /** Vrai si l'échange est arrivé sur {@code portDeManagement} (≤ 0 ⇒ jamais). */
    public static boolean estLeSien(ServerWebExchange exchange, int portDeManagement) {
        if (portDeManagement <= 0) {
            return false;
        }
        InetSocketAddress local = exchange.getRequest().getLocalAddress();
        return local != null && local.getPort() == portDeManagement;
    }
}
