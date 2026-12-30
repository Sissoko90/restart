package com.restart.order_service.dto.request;

import jakarta.validation.constraints.Size;

import java.util.List;

// La liste de preuves est bornee des la validation : @Size(max = 8) rend un 400
// lisible plutot que de laisser le service tronquer en silence.

/**
 * La version de la boutique sur un retour.
 *
 * <p>La boutique n'arbitre pas : elle depose SA version, que Sankadi pese avant
 * de trancher. Le texte comme les preuves sont facultatifs pris isolement, mais
 * une observation vide des deux n'apporte rien — le service refuse ce cas.
 *
 * <p>{@code preuves} porte des REFERENCES media (identifiants rendus par
 * media-service au depot), jamais les binaires : la commande n'en garde qu'un
 * pointeur. La liste est bornee cote service.
 */
public record ObservationVendeurRequest(
        @Size(max = 2000) String observation,
        @Size(max = 8) List<String> preuves) {
}
