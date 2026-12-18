package com.restart.market_service.security;

import com.restart.market_service.entities.Produit;
import com.restart.market_service.enums.StatutModeration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La decision unitaire de visibilite, cas par cas.
 *
 * <h2>Pourquoi une table de verite et non quelques exemples</h2>
 *
 * Les conditions se combinent, et c'est le genre de regle ou l'on teste le cas
 * evident — un particulier ne voit pas un produit reserve aux pros — en oubliant
 * celui qui coute : un article APPROUVE dont la BOUTIQUE est suspendue, ou un
 * article de DETAIL d'un autre pays face a un professionnel (le gros est
 * transfrontalier, le detail ne l'est pas).
 *
 * <p>Cette classe double {@code RegleDeVisibiliteUniqueTest}, qui verifie que la
 * clause SQL existe en un seul endroit. Celle-ci verifie ce que la regle DECIDE.
 */
@DisplayName("PorteeDuCatalogue — qui voit quoi")
class PorteeDuCatalogueTest {

    private static final UUID MA_BOUTIQUE = UUID.randomUUID();
    private static final UUID AUTRE_BOUTIQUE = UUID.randomUUID();

    private static Produit produit(UUID boutique, boolean accParticulier, boolean accPro,
                                   StatutModeration statut, boolean actif, String pays) {
        Produit produit = new Produit();
        produit.setBoutiqueId(boutique);
        produit.setAccessibleParticulier(accParticulier);
        produit.setAccessiblePro(accPro);
        produit.setStatutModeration(statut);
        produit.setActif(actif);
        produit.setPays(pays);
        return produit;
    }

    private static PorteeDuCatalogue particulier(String pays) {
        return new PorteeDuCatalogue("u1", pays, null, false, false);
    }

    private static PorteeDuCatalogue professionnel(String pays) {
        return new PorteeDuCatalogue("u1", pays, MA_BOUTIQUE, true, false);
    }

    private static PorteeDuCatalogue vendeurNonApprouve() {
        return new PorteeDuCatalogue("u1", "ML", MA_BOUTIQUE, false, false);
    }

    // ==================================================================
    @Nested
    @DisplayName("Un particulier")
    class Particulier {

        @ParameterizedTest(name = "pays {0}, accessibleParticulier {1} -> {2}")
        @CsvSource({
                "ML, true,  true",   // detail de SON pays -> voit
                "SN, true,  false",  // detail d'un autre pays -> pays ne correspond pas
                "ML, false, false",  // pas de canal detail (gros seulement) -> invisible
                "SN, false, false"})
        @DisplayName("ne voit que le DETAIL de SON pays")
        void sonPaysEtLeDetail(String paysDuProduit, boolean accParticulier, boolean attendu) {
            // accessiblePro=true : sans effet pour un particulier, qui n'est pas pro.
            var produit = produit(AUTRE_BOUTIQUE, accParticulier, true,
                    StatutModeration.APPROUVE, true, paysDuProduit);
            assertThat(particulier("ML").voit(produit, true))
                    .withFailMessage("""
                            Un particulier de ML face a un article (detail=%s) du pays %s.
                            Attendu : %s.

                            La regle : canal particulier ET son pays. Les deux, pas \
                            l'une ou l'autre.""", accParticulier, paysDuProduit, attendu)
                    .isEqualTo(attendu);
        }

        /**
         * LE CAS QU'ON OUBLIE : un article parfait d'une boutique suspendue.
         * L'etat vit sur la boutique, c'est la jointure qui le porte en SQL.
         */
        @Test
        @DisplayName("ne voit rien d'une boutique NON approuvee, meme un article parfait")
        void boutiqueNonApprouvee() {
            var parfait = produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.APPROUVE, true, "ML");
            assertThat(particulier("ML").voit(parfait, false)).isFalse();
        }

        @Test
        @DisplayName("ne voit pas un article EN ATTENTE de moderation")
        void enAttente() {
            assertThat(particulier("ML").voit(produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.EN_ATTENTE, true, "ML"), true)).isFalse();
        }

        @Test
        @DisplayName("ne voit pas un article retire de la vitrine par son vendeur")
        void inactif() {
            assertThat(particulier("ML").voit(produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.APPROUVE, false, "ML"), true)).isFalse();
        }

        /**
         * Sans pays connu (user-service injoignable), un particulier ne voit
         * RIEN : il voit moins, jamais plus.
         */
        @Test
        @DisplayName("sans pays connu, ne voit rien")
        void sansPays() {
            assertThat(particulier(null).voit(produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.APPROUVE, true, "ML"), true)).isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Un professionnel")
    class Professionnel {

        @ParameterizedTest(name = "pays du produit {0}")
        @ValueSource(strings = {"ML", "SN"})
        @DisplayName("voit le GROS de tous les pays (transfrontalier)")
        void grosTransfrontalier(String paysDuProduit) {
            // Produit de GROS seulement (pas de canal detail), un autre pays.
            assertThat(professionnel("ML").voit(produit(AUTRE_BOUTIQUE, false, true,
                    StatutModeration.APPROUVE, true, paysDuProduit), true))
                    .withFailMessage("Un pro de ML ne voit pas le gros du pays %s.", paysDuProduit)
                    .isTrue();
        }

        @Test
        @DisplayName("peut aussi acheter au DETAIL, dans son pays")
        void detailChezLui() {
            // Detail seulement (pas de canal pro), meme pays que le pro.
            assertThat(professionnel("ML").voit(produit(AUTRE_BOUTIQUE, true, false,
                    StatutModeration.APPROUVE, true, "ML"), true)).isTrue();
        }

        @Test
        @DisplayName("ne voit PAS le detail-seul d'un autre pays (le detail n'est pas transfrontalier)")
        void pasLeDetailDUnAutrePays() {
            assertThat(professionnel("ML").voit(produit(AUTRE_BOUTIQUE, true, false,
                    StatutModeration.APPROUVE, true, "SN"), true))
                    .withFailMessage("""
                            Un pro de ML voit le DETAIL-seul d'un article du SN.

                            Seul le GROS est transfrontalier. Un article vendu seulement \
                            au detail reste limite a son pays, meme pour un pro.""")
                    .isFalse();
        }

        @Test
        @DisplayName("ne voit pas l'article NON APPROUVE d'un confrere")
        void pasLeNonApprouveDesAutres() {
            assertThat(professionnel("ML").voit(produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.EN_ATTENTE, true, "ML"), true)).isFalse();
        }

        @Test
        @DisplayName("ne voit rien d'une boutique suspendue, fut-elle professionnelle")
        void pasLesBoutiquesSuspendues() {
            assertThat(professionnel("ML").voit(produit(AUTRE_BOUTIQUE, false, true,
                    StatutModeration.APPROUVE, true, "SN"), false)).isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Un vendeur face a SES articles")
    class SesPropresArticles {

        @Test
        @DisplayName("les voit meme si la boutique n'est pas encore approuvee")
        void sesArticlesAvantApprobation() {
            assertThat(vendeurNonApprouve().voit(produit(MA_BOUTIQUE, true, true,
                    StatutModeration.EN_ATTENTE, false, "SN"), false))
                    .withFailMessage("Un vendeur ne voit pas ses propres articles.")
                    .isTrue();
        }

        @Test
        @DisplayName("ne voit pas pour autant ceux des autres")
        void pasCeuxDesAutres() {
            assertThat(vendeurNonApprouve().voit(produit(AUTRE_BOUTIQUE, false, true,
                    StatutModeration.APPROUVE, true, "ML"), true)).isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Un administrateur")
    class Administrateur {

        @Test
        @DisplayName("voit tout, y compris ce qui n'est pas publie")
        void voitTout() {
            var portee = PorteeDuCatalogue.administrateur("admin");
            assertThat(portee.voit(produit(AUTRE_BOUTIQUE, false, true,
                    StatutModeration.EN_ATTENTE, false, "SN"), false)).isTrue();
        }

        @Test
        @DisplayName("n'a ni pays ni boutique : sa portee n'en depend pas")
        void sansPaysNiBoutique() {
            var portee = PorteeDuCatalogue.administrateur("admin");
            assertThat(portee.pays()).isNull();
            assertThat(portee.boutiqueId()).isNull();
            assertThat(portee.professionnel()).isFalse();
        }
    }

    // ==================================================================
    @Nested
    @DisplayName("Les cas limites")
    class CasLimites {

        @Test
        @DisplayName("un produit nul n'est visible de personne, pas meme d'un admin")
        void produitNul() {
            assertThat(PorteeDuCatalogue.administrateur("admin").voit(null, true)).isFalse();
        }

        /**
         * Une portee vide (contexte de securite absent) ne doit rien montrer :
         * l'inverse ferait d'une panne d'authentification une ouverture.
         */
        @Test
        @DisplayName("une portee vide ne voit rien")
        void porteeVide() {
            var vide = new PorteeDuCatalogue(null, null, null, false, false);
            assertThat(vide.voit(produit(AUTRE_BOUTIQUE, true, true,
                    StatutModeration.APPROUVE, true, "ML"), true)).isFalse();
        }
    }
}
