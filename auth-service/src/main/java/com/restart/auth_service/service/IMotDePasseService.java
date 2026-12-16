package com.restart.auth_service.service;

import reactor.core.publisher.Mono;

/**
 * Hachage et verification de mot de passe, hors de l'EventLoop.
 *
 * <h2>Le defaut que ce service corrige</h2>
 *
 * {@code passwordEncoder.matches(...)} et {@code encode(...)} etaient appeles
 * <b>directement</b> dans les chaines reactives, a huit endroits. Sur une
 * requete WebFlux, cela place le calcul sur un thread d'EventLoop Netty.
 *
 * <p>Mesure sur la machine de developpement : une verification
 * {@code BCryptPasswordEncoder(12)} prend <b>241 ms</b>. {@code NettyConfig}
 * alloue autant d'EventLoops que de coeurs — dix ici. Dix tentatives de
 * connexion simultanees immobilisaient donc toute la capacite de traitement du
 * service pendant un quart de seconde : controles de sante, lectures de profil,
 * OTP et accuses de reception SMS attendaient derriere.
 *
 * <p>Une requete HTTP qui coute 241 ms de CPU est un <b>amplificateur</b> : le
 * levier de deni de service le moins cher de la plateforme.
 *
 * <h2>Pourquoi BlockHound ne pouvait pas le voir</h2>
 *
 * Il instrumente les appels <b>bloquants</b> — entrees-sorties,
 * {@code Thread.sleep}, attentes de verrou. Une boucle de calcul n'en est pas
 * un. La garantie « zero blocage » du depot, pourtant verifiee par
 * {@code NoBlockingCallsTest}, avait donc un angle mort exactement la ou se
 * trouve le travail CPU le plus lourd. Ce n'est pas un defaut du test : c'est
 * la limite de l'outil, et elle se comble par le garde-fou de source
 * {@code HachageHorsEventLoopTest}.
 *
 * <h2>Pourquoi un service et non huit appels enveloppes</h2>
 *
 * Envelopper chaque site dans {@code Mono.fromCallable(...).subscribeOn(...)}
 * aurait fait huit copies de la meme decision, et le neuvieme site l'aurait
 * oubliee. Un detenteur unique rend en outre la regle verifiable : aucun autre
 * fichier n'a le droit de toucher au {@code PasswordEncoder}.
 */
public interface IMotDePasseService {

    /**
     * Verifie un mot de passe contre son empreinte.
     *
     * <p>Rend {@code false} plutot qu'une erreur si l'empreinte est absente :
     * un compte cree par un parcours sans mot de passe — OAuth2, biometrie — ne
     * doit pas faire echouer la comparaison autrement qu'un mot de passe faux,
     * sans quoi la reponse distinguerait les deux.
     */
    Mono<Boolean> correspond(String motDePasseEnClair, String empreinte);

    /** Calcule l'empreinte d'un mot de passe. */
    Mono<String> chiffrer(String motDePasseEnClair);

    /**
     * Fait le MEME travail qu'une verification de mot de passe, contre une
     * empreinte factice, puis jette le resultat.
     *
     * <h2>A quoi cela sert : fermer un oracle de temps</h2>
     *
     * Quand un compte est INCONNU, le chemin de connexion n'avait aucune
     * empreinte a comparer : il refusait aussitot, sans payer les ~241 ms d'un
     * BCrypt. Un compte EXISTANT, lui, les payait. La difference de temps de
     * reponse disait donc « ce compte existe » — exactement l'enumeration que le
     * code d'erreur uniforme ({@code INVALID_CREDENTIALS}) cherche a empecher.
     *
     * <p>Cette methode egalise les deux chemins : sur un compte inconnu, on
     * compare le mot de passe presente a une empreinte bidon, ce qui coute le
     * meme calcul qu'une vraie verification. Le resultat (toujours faux) est
     * ignore — seul le TEMPS compte.
     *
     * <h2>Pourquoi l'empreinte factice vit ICI</h2>
     *
     * Ce service est le seul detenteur du {@code PasswordEncoder}. L'empreinte
     * bidon doit avoir le meme facteur de cout que les vraies pour couter le meme
     * temps ; la calculer ailleurs supposerait de connaitre ce facteur, donc de
     * dupliquer une decision qui n'a qu'un seul proprietaire.
     *
     * @param motDePasseEnClair le mot de passe presente, compare pour de vrai
     * @return un {@code Mono<Void>} qui se termine une fois le calcul fait
     */
    Mono<Void> egaliserLeTemps(String motDePasseEnClair);
}
