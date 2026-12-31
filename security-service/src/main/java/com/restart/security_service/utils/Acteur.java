package com.restart.security_service.utils;

/**
 * Un administrateur agissant.
 *
 * <p>{@code id} est le sujet du jeton — un UUID stable, unique et non
 * reattribue : c'est lui qui FAIT FOI dans le journal d'audit. {@code libelle}
 * est un nom lisible (email, a defaut nom ou username) pose par le filtre JWT,
 * pour l'affichage. Le libelle ACCOMPAGNE l'identifiant dans une colonne
 * distincte ; il ne le remplace jamais, car un claim d'affichage peut changer.
 */
public record Acteur(String id, String libelle) {
}
