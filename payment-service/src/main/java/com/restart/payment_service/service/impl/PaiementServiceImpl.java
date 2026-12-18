package com.restart.payment_service.service.impl;

import com.restart.payment_service.dto.request.InitierPaiementRequest;
import com.restart.payment_service.dto.request.NotificationOrangeRequest;
import com.restart.payment_service.dto.response.InitierPaiementResponse;
import com.restart.payment_service.dto.response.PaiementStatutResponse;
import com.restart.payment_service.entity.Payment;
import com.restart.payment_service.entity.PaymentProvider;
import com.restart.payment_service.enums.CodeErreurPaiement;
import com.restart.payment_service.enums.CodeFournisseur;
import com.restart.payment_service.enums.StatutPaiement;
import com.restart.payment_service.exception.PaiementException;
import com.restart.payment_service.exception.ReferenceUniqueDejaVueException;
import com.restart.payment_service.repository.PaymentProviderRepository;
import com.restart.payment_service.repository.PaymentRepository;
import com.restart.payment_service.service.ConfigurationSecretsFournisseurs;
import com.restart.payment_service.service.IPaiementService;
import com.restart.payment_service.service.fournisseur.IFournisseurDePaiement;
import com.restart.payment_service.service.fournisseur.SelecteurDeFournisseur;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestration du cycle de vie d'un paiement.
 *
 * <h2>Initiation</h2>
 * L'appelant de confiance fixe le montant. On choisit le fournisseur (demandé s'il
 * est actif, sinon le défaut), on vérifie que ses secrets sont bien présents et que
 * le montant tient dans ses bornes, puis on appelle le fournisseur. Un
 * {@code order_id} déjà vu (Orange 1204) déclenche une régénération de la référence
 * et UN seul réessai.
 *
 * <h2>Notification (webhook)</h2>
 * Le {@code notif_token} n'est qu'une première barrière (il identifie le paiement et
 * prouve que l'émetteur le connaît). Le statut réel est TOUJOURS reconfirmé auprès du
 * fournisseur — c'est lui qui fait foi. Un paiement déjà dans un statut terminal
 * n'est jamais retouché (idempotence contre les rejeux et les doubles notifications).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaiementServiceImpl implements IPaiementService {

    private static final Set<String> STATUTS_TERMINAUX = Set.of(
            StatutPaiement.REUSSIE.name(),
            StatutPaiement.ECHOUEE.name(),
            StatutPaiement.EXPIREE.name(),
            StatutPaiement.ANNULEE.name());

    private final PaymentRepository paymentRepository;
    private final PaymentProviderRepository providerRepository;
    private final SelecteurDeFournisseur selecteur;
    private final ConfigurationSecretsFournisseurs secrets;
    private final com.restart.payment_service.service.PublicateurDeStatutPaiement publicateurDeStatut;

    // ------------------------------------------------------------------
    // Initiation
    // ------------------------------------------------------------------
    @Override
    public Mono<InitierPaiementResponse> initier(InitierPaiementRequest demande) {
        return choisirFournisseur(demande.provider())
                .flatMap(provider -> {
                    validerMontant(provider, demande.montant());
                    CodeFournisseur code = CodeFournisseur.valueOf(provider.getCode());
                    IFournisseurDePaiement impl = selecteur.pour(code);
                    Payment paiement = construire(demande, provider);
                    return initierAvecReessai(impl, paiement, 1)
                            .flatMap(paymentRepository::save)
                            .map(p -> new InitierPaiementResponse(
                                    p.getId(), p.getPaymentUrl(), p.getStatut()));
                });
    }

    /**
     * Fournisseur demandé s'il est fourni ET actif ; sinon le fournisseur par
     * défaut. Dans tous les cas, les secrets doivent être présents en environnement
     * (un fournisseur actif en base mais déconfiguré depuis est refusé proprement,
     * pas remonté comme une indisponibilité).
     */
    private Mono<PaymentProvider> choisirFournisseur(CodeFournisseur demande) {
        Mono<PaymentProvider> source = (demande != null)
                ? providerRepository.findById(demande.name())
                        .filter(PaymentProvider::isActif)
                        .switchIfEmpty(Mono.error(new PaiementException(
                                CodeErreurPaiement.FOURNISSEUR_INACTIF,
                                "Fournisseur " + demande + " indisponible")))
                : providerRepository.findByDefautTrue()
                        .switchIfEmpty(Mono.error(new PaiementException(
                                CodeErreurPaiement.FOURNISSEUR_INACTIF,
                                "Aucun fournisseur de paiement par défaut")));
        return source.flatMap(provider -> {
            CodeFournisseur code = CodeFournisseur.valueOf(provider.getCode());
            if (!secrets.estConfigure(code)) {
                return Mono.error(new PaiementException(CodeErreurPaiement.FOURNISSEUR_INACTIF,
                        "Fournisseur " + code + " non configuré"));
            }
            return Mono.just(provider);
        });
    }

    private void validerMontant(PaymentProvider provider, BigDecimal montant) {
        BigDecimal min = provider.getMontantMin();
        BigDecimal max = provider.getMontantMax();
        if (min != null && montant.compareTo(min) < 0) {
            throw new PaiementException(CodeErreurPaiement.MONTANT_HORS_BORNES,
                    "Montant inférieur au minimum " + min);
        }
        if (max != null && montant.compareTo(max) > 0) {
            throw new PaiementException(CodeErreurPaiement.MONTANT_HORS_BORNES,
                    "Montant supérieur au maximum " + max);
        }
    }

    private Payment construire(InitierPaiementRequest demande, PaymentProvider provider) {
        Instant maintenant = Instant.now();
        // La devise envoyée au fournisseur est celle CONFIGURÉE sur le provider
        // (compte marchand : OUV en bac à sable Orange, XOF en prod), et NON la
        // devise commerciale de la commande : c'est le rail de paiement qui
        // dicte la devise acceptée. La devise de la requête ne sert que de repli
        // si le provider n'en déclare pas.
        String devise = (provider.getDevise() != null && !provider.getDevise().isBlank())
                ? provider.getDevise() : demande.devise();
        return Payment.builder()
                .id(UUID.randomUUID())
                .commandeId(demande.commandeId())
                .utilisateurId(demande.utilisateurId())
                .provider(provider.getCode())
                .referenceUnique(genererReference(demande.commandeId()))
                .montant(demande.montant())
                .devise(devise)
                .statut(StatutPaiement.INITIEE.name())
                .lang(demande.lang())
                .createdAt(maintenant)
                .updatedAt(maintenant)
                .newEntity(true)
                .build();
    }

    /**
     * Appelle le fournisseur ; sur {@link ReferenceUniqueDejaVueException} (Orange
     * 1204), régénère la référence et réessaie {@code essaisRestants} fois. Au-delà,
     * on conclut à un refus d'initiation (ce n'est pas une indisponibilité).
     */
    private Mono<Payment> initierAvecReessai(IFournisseurDePaiement impl, Payment paiement, int essaisRestants) {
        return impl.initier(paiement)
                .onErrorResume(ReferenceUniqueDejaVueException.class, e -> {
                    if (essaisRestants <= 0) {
                        return Mono.error(new PaiementException(CodeErreurPaiement.INITIATION_REFUSEE,
                                "Référence de paiement déjà vue, réessai épuisé"));
                    }
                    paiement.setReferenceUnique(genererReference(paiement.getCommandeId()));
                    paiement.setUpdatedAt(Instant.now());
                    return initierAvecReessai(impl, paiement, essaisRestants - 1);
                });
    }

    /** Référence unique envoyée au fournisseur : {@code <commandeId>-<suffixe aléatoire>}. */
    private String genererReference(String commandeId) {
        return commandeId + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    // ------------------------------------------------------------------
    // Notification (webhook)
    // ------------------------------------------------------------------
    @Override
    public Mono<Void> traiterNotification(NotificationOrangeRequest notification) {
        if (notification == null || notification.notifToken() == null
                || notification.notifToken().isBlank()) {
            log.warn("Notification de paiement sans notif_token — ignorée");
            return Mono.empty();
        }
        return paymentRepository.findByNotifToken(notification.notifToken())
                .flatMap(paiement -> {
                    // Barrière 1 : l'émetteur connaît le notif_token (lookup ci-dessus).
                    // On NE conclut PAS sur le corps du webhook — on reconfirme.
                    if (estTerminal(paiement.getStatut())) {
                        log.info("Paiement {} déjà terminal ({}) — notification ignorée (idempotent)",
                                paiement.getId(), paiement.getStatut());
                        return Mono.<Void>empty();
                    }
                    CodeFournisseur code = CodeFournisseur.valueOf(paiement.getProvider());
                    return selecteur.pour(code).verifierStatut(paiement)
                            .flatMap(statutReel -> appliquerStatut(
                                    paiement, statutReel, notification.txnid()));
                })
                .switchIfEmpty(Mono.fromRunnable(() -> log.warn(
                        "Notification de paiement : notif_token inconnu — rien à faire")))
                .then();
    }

    // ------------------------------------------------------------------
    // Consultation (propriétaire)
    // ------------------------------------------------------------------
    @Override
    public Mono<PaiementStatutResponse> consulterStatut(UUID id, String utilisateurId) {
        return paymentRepository.findById(id)
                .filter(p -> appartientA(p, utilisateurId))
                .switchIfEmpty(Mono.error(new PaiementException(
                        CodeErreurPaiement.PAIEMENT_INTROUVABLE, "Paiement introuvable")))
                .flatMap(paiement -> {
                    if (estTerminal(paiement.getStatut())) {
                        return Mono.just(paiement);
                    }
                    CodeFournisseur code = CodeFournisseur.valueOf(paiement.getProvider());
                    return selecteur.pour(code).verifierStatut(paiement)
                            .flatMap(statutReel -> appliquerStatut(paiement, statutReel, null)
                                    .thenReturn(paiement))
                            .onErrorResume(e -> {
                                // Un fournisseur momentanément injoignable ne doit pas
                                // transformer une consultation en panne : on rend le
                                // dernier statut connu.
                                log.warn("Statut non rafraîchi pour {} : {}", id, e.toString());
                                return Mono.just(paiement);
                            });
                })
                .map(PaiementStatutResponse::de);
    }

    private boolean appartientA(Payment paiement, String utilisateurId) {
        return paiement.getUtilisateurId() != null
                && paiement.getUtilisateurId().equals(utilisateurId);
    }

    // ------------------------------------------------------------------
    // Application d'un statut + point d'extension terminal
    // ------------------------------------------------------------------
    private Mono<Void> appliquerStatut(Payment paiement, StatutPaiement statutReel, String txnid) {
        paiement.setStatut(statutReel.name());
        if (txnid != null && !txnid.isBlank()) {
            paiement.setTxnid(txnid);
        }
        paiement.setUpdatedAt(Instant.now());
        return paymentRepository.save(paiement)
                .flatMap(sauve -> estTerminal(sauve.getStatut())
                        ? onStatutTerminal(sauve)
                        : Mono.empty());
    }

    /**
     * Le paiement vient d'atteindre un statut TERMINAL : on publie l'événement
     * générique du statut.
     *
     * <h3>payment-service reste agnostique</h3>
     * On émet un {@link com.restart.commons.paiement.PaiementStatutEvent} — un
     * identifiant de paiement, un statut, une référence opaque — sur une file
     * dont le contrat vit dans platform-commons. Ce service ne sait pas qu'il
     * existe des commandes ; c'est order-service qui, en consommant, fera avancer
     * la sienne sur un encaissement réussi. Aucun import d'un service métier.
     *
     * <h3>La publication ne compromet pas l'application du statut</h3>
     * Le statut est déjà enregistré en base. L'émission est best-effort (voir
     * {@link com.restart.payment_service.service.PublicateurDeStatutPaiement}) :
     * un échec Kafka est journalisé, pas propagé.
     */
    private Mono<Void> onStatutTerminal(Payment paiement) {
        log.info("Paiement {} terminal : {} (commande {})",
                paiement.getId(), paiement.getStatut(), paiement.getCommandeId());

        var evenement = com.restart.commons.paiement.PaiementStatutEvent.de(
                paiement.getCommandeId(),
                paiement.getId() == null ? null : paiement.getId().toString(),
                paiement.getStatut(),
                paiement.getTxnid());

        return publicateurDeStatut.publier(evenement);
    }

    private boolean estTerminal(String statut) {
        return statut != null && STATUTS_TERMINAUX.contains(statut);
    }
}
