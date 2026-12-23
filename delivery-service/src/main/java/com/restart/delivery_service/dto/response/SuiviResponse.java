package com.restart.delivery_service.dto.response;

import com.restart.delivery_service.enums.StatutLivraison;

/**
 * L'état du suivi d'une mission en UN appel, pour l'écran de l'acheteur.
 *
 * <h2>Un seul aller-retour, pas trois</h2>
 *
 * L'écran de suivi veut trois choses en même temps : où en est la mission, où
 * est le livreur, et dans combien de temps. Les exposer en trois endpoints
 * ({@code /position}, {@code /eta}, la mission) ferait tripler les requêtes d'un
 * écran qui rafraîchit en boucle. Cet agrégat les réunit, en lisant la position
 * UNE fois et en calculant l'ETA à partir de CETTE position.
 *
 * <h2>Le statut est toujours là, le reste est facultatif</h2>
 *
 * {@code statut} est rendu dans tous les cas : même « livré » ou « en
 * préparation » est une information utile à l'acheteur. {@code suiviActif} dit si
 * la mission est dans la fenêtre où une position vit (de l'affectation à la
 * remise). Hors de cette fenêtre, {@code position} et {@code eta} sont nuls — et
 * dans la fenêtre ils peuvent l'être aussi, tant qu'aucun relevé n'est arrivé ou
 * si geo est injoignable : l'écran affiche alors le statut seul.
 */
public record SuiviResponse(
        StatutLivraison statut,
        boolean suiviActif,
        PositionResponse position,
        EtaResponse eta) {
}
