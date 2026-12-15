package com.restart.media_service.config;

import com.restart.media_service.entity.DocumentTypeConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Le garde-fou de la decision de securite : QUI peut etre signe sans proprietaire.
 *
 * <h2>Ce que ce test protege</h2>
 *
 * {@code estSignableSansProprietaire()} accorde le droit de signer un lien de
 * telechargement pour quelqu'un d'AUTRE que le deposant. Sur un RCCM, un NIF ou
 * une piece d'identite, c'est une fuite : le document d'une personne devient
 * lisible par un tiers. Sur une photo de produit, c'est l'inverse qu'on veut —
 * elle doit s'afficher a tout acheteur.
 *
 * <p>Ce drapeau est pose a {@code false} par defaut, et un seul type le porte a
 * {@code true}. Le jour ou quelqu'un l'ajoutera a un type par copier-coller —
 * c'est exactement ainsi que les fuites naissent —, ce test tombe.
 *
 * <h2>Pourquoi lire la liste et non la base</h2>
 *
 * La liste du seeder est la SOURCE : c'est elle qui ecrit la base au demarrage.
 * La tester ici, sans conteneur, fixe la decision a l'endroit ou elle se prend.
 */
@DisplayName("Types signables sans proprietaire — la fuite a ne pas ouvrir")
class TypesSignablesTest {

    private final DocumentTypeSeeder seeder = new DocumentTypeSeeder(null, null);

    /**
     * Les SEULS types signables sans proprietaire, et c'est une liste fermee par
     * decision de securite : une photo de produit et les deux images PUBLIQUES
     * d'une boutique (logo, couverture). Toutes trois sont faites pour etre vues
     * d'un tiers. Ajouter un code ici est une decision assumee de publication —
     * jamais un RCCM, un NIF ou une piece d'identite.
     */
    private static final List<String> SIGNABLES_ATTENDUS =
            List.of("PHOTO_PRODUIT", "LOGO_BOUTIQUE", "COUVERTURE_BOUTIQUE",
                    "IMAGE_CATEGORIE", "IMAGE_BOUTIQUE", "IMAGE_MARQUE");

    @Test
    @DisplayName("seuls la photo de produit et les images de boutique sont signables")
    void seulsLesTypesPublicsSontSignables() {
        List<DocumentTypeConfig> signables = seeder.getInitialDocumentTypes().stream()
                .filter(DocumentTypeConfig::estSignableSansProprietaire)
                .toList();

        assertThat(signables)
                .withFailMessage("""
                        Un type HORS de la liste publique est devenu signable sans \
                        proprietaire. C'est une fuite : le document d'une personne \
                        (RCCM, NIF, piece d'identite) deviendrait lisible par un \
                        tiers via /internal/media/liens. Attendus : %s. \
                        Trouves : %s""",
                        SIGNABLES_ATTENDUS,
                        signables.stream().map(DocumentTypeConfig::getCode).toList())
                .extracting(DocumentTypeConfig::getCode)
                .containsExactlyInAnyOrderElementsOf(SIGNABLES_ATTENDUS);
    }

    @Test
    @DisplayName("tout type signable n'accepte que des images, jamais un PDF")
    void lesTypesSignablesNAcceptentQueDesImages() {
        List<DocumentTypeConfig> signables = seeder.getInitialDocumentTypes().stream()
                .filter(DocumentTypeConfig::estSignableSansProprietaire)
                .toList();

        assertThat(signables)
                .withFailMessage("Aucun type signable trouve : la chaine d'affichage "
                        + "des images publiques serait morte.")
                .isNotEmpty();

        assertThat(signables)
                .allSatisfy(type -> assertThat(type.getAcceptedMimeTypes())
                        .withFailMessage("""
                                Le type signable %s accepte un type non-image : %s. \
                                Signable pour des tiers, un PDF accepte ici serait un \
                                document arbitraire rendu public.""",
                                type.getCode(), type.getAcceptedMimeTypes())
                        .isNotEmpty()
                        .allSatisfy(mime -> assertThat(mime).startsWith("image/")));
    }
}
