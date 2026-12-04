package com.abdatytch.commons.erreur;

import org.springframework.http.HttpStatus;

/**
 * Un code d'erreur de la plateforme.
 *
 * <p>Chaque service définit son PROPRE catalogue (un enum qui implémente cette
 * interface) : les valeurs peuvent différer d'un service à l'autre. Ce qui est
 * partagé, c'est la FORME — un code porte toujours trois choses :
 *
 * <ul>
 *   <li>{@link #code()} : la chaîne stable rendue au client (ex. {@code AUTH_1002}).
 *       C'est le contrat : le frontend compare le code, jamais le message.</li>
 *   <li>{@link #messageParDefaut()} : le libellé français, qui peut porter des
 *       gabarits positionnels {@code {0}}, {@code {1}}… interpolés au jet.</li>
 *   <li>{@link #statut()} : le statut HTTP que ce code entraîne. Le statut est
 *       ainsi une propriété DU code, et non plus déduite d'un préfixe par un
 *       {@code switch} dans le gestionnaire d'exceptions.</li>
 * </ul>
 */
public interface CodeErreur {

    /** La chaîne stable rendue au client (le contrat). */
    String code();

    /** Le libellé français par défaut, éventuellement à gabarits {@code {0}}. */
    String messageParDefaut();

    /** Le statut HTTP qu'entraîne ce code. */
    HttpStatus statut();
}
