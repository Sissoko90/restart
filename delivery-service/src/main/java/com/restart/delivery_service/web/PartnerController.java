package com.restart.delivery_service.web;

import com.restart.delivery_service.dto.response.LivraisonResponse;
import com.restart.delivery_service.dto.response.OffreLivreurResponse;
import com.restart.delivery_service.service.PartnerApiLectureService;
import com.restart.delivery_service.util.AppelantPartenaire;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * L'API machine-à-machine du PARTENAIRE ({@code /partner/**}) : son propre
 * système lit ses offres et ses missions sans personne connectée.
 *
 * <h2>Pas de JWT, une identité par clé + secret</h2>
 *
 * L'appelant s'authentifie par {@code X-Partner-Key} + {@code X-Partner-Secret}
 * ({@code PartnerApiAuthWebFilter}) ; son identité (le {@code partenaireId}) est
 * lue par {@link AppelantPartenaire}, jamais depuis un paramètre. La portée est
 * scellée dessus par le service, qui rend 404 hors périmètre (IDOR). Aucune
 * règle d'accès n'est écrite ici.
 *
 * <p>Routé par {@code gateway.produit.routes} ({@code /api/v1/partner} →
 * {@code /partner}, préfixe retiré par la passerelle ; chemin public au JWT de la
 * passerelle, mais signé HMAC et authentifié par clé en aval).
 */
@RestController
@RequestMapping("/partner")
public class PartnerController {

    private final PartnerApiLectureService lecture;

    public PartnerController(PartnerApiLectureService lecture) {
        this.lecture = lecture;
    }

    /** Mes offres d'affectation encore ouvertes, chacune avec l'aperçu (sans PII) de sa mission. */
    @GetMapping("/offres")
    public Flux<OffreLivreurResponse> offres() {
        return AppelantPartenaire.identifiant().flatMapMany(lecture::offres);
    }

    /** Mes missions confiées, plus récentes d'abord, paginées. */
    @GetMapping("/missions")
    public Flux<LivraisonResponse> missions(@RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "50") int taille) {
        return AppelantPartenaire.identifiant().flatMapMany(id -> lecture.missions(id, page, taille));
    }

    /** Le détail d'UNE de mes missions (avec coordonnées de remise). 404 hors périmètre. */
    @GetMapping("/missions/{id}")
    public Mono<LivraisonResponse> mission(@PathVariable UUID id) {
        return AppelantPartenaire.identifiant().flatMap(partenaireId -> lecture.mission(partenaireId, id));
    }
}
