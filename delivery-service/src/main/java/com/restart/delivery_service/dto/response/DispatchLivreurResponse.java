package com.restart.delivery_service.dto.response;

import java.util.UUID;

/**
 * Un livreur vu de la CONSOLE DE DISPATCH : son identité, son véhicule, son statut
 * d'exploitation (libre / occupé) et sa dernière position connue.
 *
 * <h2>« Libre / occupé » se déduit des missions, pas de la charge</h2>
 *
 * {@code statut} vaut {@code OCCUPE} dès qu'un livreur porte au moins une mission
 * active (affectée, collectée, en livraison), {@code LIBRE} sinon. On le dérive du
 * nombre de missions actives ({@code missionsActives}) — une mesure directe et
 * toujours juste — plutôt que de {@code chargeCourante}, compteur qui ne sert qu'au
 * classement du dispatch. Le dispatcheur cercle en VERT un livreur libre, en ROUGE
 * un occupé.
 *
 * <h2>Position FRAÎCHE, ou absente</h2>
 *
 * {@code latitude}/{@code longitude} ne sont renseignées que si le livreur a signalé
 * une position récente (clé Redis non expirée) ; sinon elles sont nulles — on le
 * liste alors sans le poser sur la carte (localisation inconnue, jamais exclu).
 */
public record DispatchLivreurResponse(
        UUID livreurId,
        String nom,
        String prenom,
        String telephone,
        String typePrestation,
        UUID vehiculeId,
        String vehiculeType,
        /** Référence média de la photo de profil du livreur (nullable) : le visage
            sur la carte. Le véhicule, lui, est rendu par une illustration PAR TYPE
            côté client — jamais une photo stockée par véhicule. */
        String photoProfil,
        String statut,
        int missionsActives,
        Integer capaciteMax,
        int chargeCourante,
        Double latitude,
        Double longitude) {
}
