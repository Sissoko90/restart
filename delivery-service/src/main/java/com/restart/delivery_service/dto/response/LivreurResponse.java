package com.restart.delivery_service.dto.response;

import java.util.UUID;

/**
 * Le profil du livreur connecté, pour son portail. Minimal à dessein : de quoi
 * savoir QUI est ce livreur et s'il est en service, sans exposer sa charge ni sa
 * zone (détails d'exploitation internes au dispatch).
 *
 * <p>L'absence de profil (l'appelant n'est pas un livreur enregistré) est rendue
 * en 404 par le service, pas par un champ : le portail n'est proposé qu'à qui en
 * a un.
 */
public record LivreurResponse(UUID id, String nom, boolean actif, String typePrestation) {
}
