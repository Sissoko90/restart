package com.restart.delivery_service.dto.response;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Les vues d'une évaluation de livreur.
 *
 * <ul>
 *   <li>{@link EvaluationResponse} — l'évaluation d'UNE course, rendue à son
 *       auteur (le client) : ses quatre notes, la globale, son commentaire.</li>
 *   <li>{@link AvisLivreur} — un avis tel qu'un ADMIN le voit dans la fiche d'un
 *       livreur : note globale, commentaire, date. <b>Sans</b> l'identité du
 *       client — un avis se lit sur le livreur, pas sur qui l'a écrit.</li>
 *   <li>{@link ResumeEvaluations} — le bilan d'un livreur : nombre d'avis,
 *       moyennes par critère et globale, et les avis récents.</li>
 * </ul>
 */
public final class EvaluationResponses {

    private EvaluationResponses() {}

    public record EvaluationResponse(
            UUID deliveryId,
            UUID livreurId,
            int proprete,
            int satisfaction,
            int delai,
            int habillement,
            BigDecimal globale,
            String commentaire,
            LocalDateTime creeLe) {}

    public record AvisLivreur(
            BigDecimal globale,
            String commentaire,
            LocalDateTime creeLe) {}

    public record ResumeEvaluations(
            long nombre,
            BigDecimal moyenneGlobale,
            BigDecimal moyenneProprete,
            BigDecimal moyenneSatisfaction,
            BigDecimal moyenneDelai,
            BigDecimal moyenneHabillement,
            List<AvisLivreur> avis) {}
}
