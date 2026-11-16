package com.abdatytch.market_service.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La vitrine du VENDEUR porte ses declinaisons, et son vrai total.
 *
 * <h2>Les deux defauts que ce garde-fou ferme</h2>
 *
 * <h3>1. Les declinaisons etaient omises</h3>
 *
 * {@code mesProduits} appelait {@code enrichir(liste, false)}, comme le
 * catalogue public. C'est juste pour le catalogue : une page de vingt cartes
 * ne montre aucune declinaison. Ce ne l'est pas pour la vitrine du vendeur,
 * ou le stock PAR DECLINAISON est precisement ce qu'on vient verifier.
 *
 * <p>Mesure du 2026-11-16, sur le service en marche :
 *
 * <pre>
 *   GET /market/boutiques/moi/produits  -> variantes: []  (trois articles)
 *   GET /market/produits/{id}           -> variantes: [2]
 * </pre>
 *
 * L'ecran vendeur affichait donc « aucune declinaison : l'article n'est pas
 * commandable » sur des articles qui en ont deux — une affirmation fausse, qui
 * envoie ajouter ce qui existe deja.
 *
 * <h3>2. Le total valait la taille de la page</h3>
 *
 * {@code PageResponse.de(liste, liste.size(), page, taille)}. Un vendeur de
 * cent cinquante articles en voyait cent, et l'ecran annoncait cent — donc
 * « vous avez tout vu ».
 *
 * <p>C'est le meme defaut que le COUNT du catalogue, qui ignorait le terme de
 * recherche. Celui-ci va dans l'autre sens : il CACHE ce qui existe, ce qui
 * est pire — le vendeur ne cherche pas ce qu'il croit absent.
 *
 * <h2>Pourquoi un test de source</h2>
 *
 * Les deux defauts sont des ARGUMENTS passes a une methode : un booleen et une
 * expression. Un test de comportement les attraperait en simulant le depot,
 * les photos, media-service et le mappeur — soit cinq simulations pour
 * verifier deux arguments. La question posee est litteralement « que passe
 * cette ligne ? », et elle se lit dans le source.
 */
@DisplayName("Ma vitrine de vendeur : declinaisons et total")
class MesProduitsTest {

    private static final Path SOURCE = Path.of(
            "src/main/java/com/abdatytch/market_service/service/impl/ProduitServiceImpl.java");

    /** Le corps de {@code mesProduits}, commentaires retires. */
    private static String corpsDeMesProduits() throws IOException {
        String source = Files.readString(SOURCE);
        int debut = source.indexOf("public Mono<PageResponse<ProduitResponse>> mesProduits(");
        assertThat(debut)
                .withFailMessage("""
                        `mesProduits` est introuvable dans %s.

                        Ce test ne protege plus rien : la methode a ete renommee ou \
                        deplacee. Reparez le test AVANT de toucher au code.""", SOURCE)
                .isGreaterThan(0);

        int fin = source.indexOf("\n    }", debut);
        String corps = source.substring(debut, fin);

        // LES COMMENTAIRES SONT RETIRES D'ABORD.
        //
        // Le correctif laisse dans ce corps des commentaires qui citent
        // `enrichir(liste, false)` et `liste.size()` pour expliquer ce qui a
        // ete corrige. Un test qui cherche ces chaines dans le corps BRUT
        // trouverait l'explication et croirait au defaut.
        //
        // C'est exactement l'erreur commise dans InscriptionPublieLEvenement-
        // Test, ou le commentaire du correctif contenait le nom de l'appel
        // qu'il decrivait : retirer l'appel ne faisait pas tomber le test.
        return corps
                .replaceAll("(?s)/\\*.*?\\*/", " ")
                .replaceAll("//[^\n]*", " ");
    }

    @Test
    @DisplayName("les declinaisons sont incluses")
    void declinaisonsIncluses() throws IOException {
        String corps = corpsDeMesProduits();

        assertThat(corps)
                .withFailMessage("""
                        `mesProduits` enrichit sans les declinaisons.

                        Corps lu : %s

                        `enrichir(liste, false)` omet variantes ET \
                        caracteristiques. Sur la vitrine du VENDEUR, le stock par \
                        declinaison est ce qu'on vient verifier, et l'ecran \
                        affiche alors « aucune declinaison : l'article n'est pas \
                        commandable » sur un article qui en a.""", corps.trim())
                .contains("enrichir(liste, true)")
                .doesNotContain("enrichir(liste, false)");
    }

    @Test
    @DisplayName("le total vient d'un COUNT, pas de la taille de la page")
    void totalReel() throws IOException {
        String corps = corpsDeMesProduits();

        assertThat(corps)
                .withFailMessage("""
                        Le total de la page vient de `liste.size()`.

                        Corps lu : %s

                        Un vendeur de cent cinquante articles en verra cent, et \
                        l'ecran annoncera cent. Le total CACHE ce qui existe, et \
                        le vendeur ne cherche pas ce qu'il croit absent.""",
                        corps.trim())
                .contains("compterParBoutique")
                .doesNotContain("liste.size()");
    }
}
