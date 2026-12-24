package com.restart.delivery_service.dto.response;

import com.restart.delivery_service.enums.StatutLivraison;

import java.util.List;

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
 *
 * <h2>La destination accompagne le suivi</h2>
 *
 * {@code destination} porte le point d'arrivée (instantané figé sur la mission),
 * pour que la carte situe le colis ET son but, et trace le trajet. Nul quand la
 * mission n'a pas de coordonnées d'arrivée (le vendeur n'a jamais posé de point) :
 * la carte montre alors le livreur seul. Ce n'est PAS une donnée vive comme la
 * position — elle ne bouge pas — mais on la joint ici pour que l'écran de suivi
 * ait tout en un appel.
 *
 * <h2>La piste de pain trace le chemin parcouru</h2>
 *
 * {@code trace} est la suite des positions récentes du livreur, du plus ancien
 * au plus récent, pour que la carte dessine le trajet DÉJÀ fait et pas seulement
 * le point courant. Liste TOUJOURS présente (jamais nulle) mais vide hors de la
 * fenêtre de suivi ou tant qu'aucun point n'a été relevé : un tableau vide se
 * dessine comme « pas encore de chemin », sans cas particulier côté écran. On la
 * joint à l'agrégat pour que la carte se redessine entièrement en un seul appel.
 */
public record SuiviResponse(
        StatutLivraison statut,
        boolean suiviActif,
        PositionResponse position,
        EtaResponse eta,
        Destination destination,
        List<PointTrace> trace) {

    /** Le point d'arrivée de la livraison (snapshot). */
    public record Destination(double latitude, double longitude) {
    }
}
