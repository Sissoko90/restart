package com.restart.market_service.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * La correction d'un article par un moderateur, AVANT sa validation.
 *
 * <h2>Correction n'est pas decision</h2>
 *
 * Un moderateur peut corriger une faute, reformuler un titre maladroit ou
 * reclasser un article dans le bon rayon ; l'article RESTE en attente apres la
 * correction — c'est la decision (approuver/rejeter) qui le publie ou le refuse.
 * Ne s'applique qu'a un article EN_ATTENTE : on ne reecrit pas un article deja
 * tranche sans repasser par une decision.
 *
 * <h2>PATCH partiel</h2>
 *
 * Tous les champs sont optionnels. {@code null} = « ne touche pas ». Pour les
 * listes, une liste NON nulle REMPLACE l'ensemble (comme les endpoints vendeur) ;
 * {@code null} laisse les caracteristiques / points-cles en place.
 */
public record CorrectionProduitRequest(
        @Size(max = 200) String nom,
        @Size(max = 20000) String description,
        Long prix,
        UUID categorieId,
        UUID marqueId,
        Boolean accessibleParticulier,
        Boolean accessiblePro,
        @Valid List<CaracteristiqueRequest> caracteristiques,
        @Valid List<PointCleRequest> pointsCles) {
}
