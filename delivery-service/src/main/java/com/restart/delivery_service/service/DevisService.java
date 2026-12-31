package com.restart.delivery_service.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Le devis d'une livraison : ce qu'on doit au livreur / partenaire.
 *
 * <h2>Quatre montants qui ne se confondent pas</h2>
 *
 * Le TARIF CLIENT est déjà calculé par geo au passage en caisse et encaissé par
 * order ; delivery le reprend tel quel (jamais recalculé). Ce service ne calcule
 * QUE la RÉMUNÉRATION du prestataire, par une règle VERSIONNÉE simple : une part
 * du tarif client, bornée par un forfait minimum. La version est figée sur la
 * mission ({@code version_regle_tarifaire}) pour qu'un changement de barème ne
 * réécrive pas une livraison déjà devisée.
 *
 * <p>Minimal par choix (tranche P2a) : part + plancher, depuis la configuration.
 * Un barème par zone / par partenaire viendra sans changer ce contrat.
 */
@Service
public class DevisService {

    private final BigDecimal partPourcent;
    private final long forfaitMinimum;
    private final String version;

    public DevisService(
            @Value("${delivery.remuneration.part-pourcent:80}") BigDecimal partPourcent,
            @Value("${delivery.remuneration.forfait-minimum:0}") long forfaitMinimum,
            @Value("${delivery.remuneration.version:v1}") String version) {
        this.partPourcent = partPourcent;
        this.forfaitMinimum = forfaitMinimum;
        this.version = version;
    }

    /**
     * Calcule la rémunération du prestataire pour un tarif client donné.
     *
     * @param tarifClient le frais déjà encaissé (unité entière), nul toléré → 0
     */
    public Devis calculer(Long tarifClient) {
        long base = tarifClient == null ? 0L : Math.max(0L, tarifClient);
        long part = partPourcent
                .multiply(BigDecimal.valueOf(base))
                .divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP)
                .longValueExact();
        long remuneration = Math.max(forfaitMinimum, part);
        return new Devis(remuneration, version);
    }

    /** Résultat du calcul : le montant dû et la version de règle appliquée. */
    public record Devis(long remuneration, String version) {
    }
}
