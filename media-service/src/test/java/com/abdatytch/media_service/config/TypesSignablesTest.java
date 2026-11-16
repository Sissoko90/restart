package com.abdatytch.media_service.config;

import com.abdatytch.media_service.entity.DocumentTypeConfig;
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

    @Test
    @DisplayName("un seul type est signable, et c'est la photo de produit")
    void unSeulTypeEstSignable() {
        List<DocumentTypeConfig> signables = seeder.getInitialDocumentTypes().stream()
                .filter(DocumentTypeConfig::estSignableSansProprietaire)
                .toList();

        assertThat(signables)
                .withFailMessage("""
                        Un type autre que la photo de produit est devenu signable \
                        sans proprietaire. C'est une fuite : le document d'une \
                        personne (RCCM, NIF, piece d'identite) deviendrait \
                        lisible par un tiers via /internal/media/liens. \
                        Types signables trouves : %s""",
                        signables.stream().map(DocumentTypeConfig::getCode).toList())
                .extracting(DocumentTypeConfig::getCode)
                .containsExactly("PHOTO_PRODUIT");
    }

    @Test
    @DisplayName("la photo de produit n'accepte que des images, jamais un PDF")
    void laPhotoNAccepteQueDesImages() {
        DocumentTypeConfig photo = seeder.getInitialDocumentTypes().stream()
                .filter(type -> "PHOTO_PRODUIT".equals(type.getCode()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "Le type PHOTO_PRODUIT a disparu du seeder : plus aucune "
                                + "photo de produit ne pourrait etre deposee."));

        assertThat(photo.getAcceptedMimeTypes())
                .withFailMessage("""
                        La photo de produit accepte un type non-image : %s. \
                        Une fiche produit affiche une image, pas un document ; \
                        et ce type etant signable pour des tiers, un PDF \
                        accepte ici serait un document arbitraire rendu public.""",
                        photo.getAcceptedMimeTypes())
                .isNotEmpty()
                .allSatisfy(mime -> assertThat(mime).startsWith("image/"));
    }
}
