package com.restart.market_service.service.impl;

import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.dto.request.CreationMarqueRequest;
import com.restart.market_service.dto.request.MajMarqueRequest;
import com.restart.market_service.dto.response.ImageVitrineResponse;
import com.restart.market_service.dto.response.MarqueResponse;
import com.restart.market_service.entities.Marque;
import com.restart.market_service.entities.MarqueImage;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.repository.MarqueImageRepository;
import com.restart.market_service.repository.MarqueRepository;
import com.restart.market_service.service.IMarqueService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Le referentiel des marques.
 *
 * <h2>Memes garde-fous que la signature d'une boutique</h2>
 *
 * Les liens (video, reseaux) sont rendus PUBLIQUEMENT : la video en iframe, les
 * reseaux en {@code <a href>}. Un schema {@code javascript:} ou un hote maquille
 * ({@code evil.com/#youtube.com}) serait un XSS stocke. On exige donc http(s) et
 * un hote EXACT en liste blanche (jamais un {@code contains()}). La validation
 * leve une erreur REACTIVE ({@code Mono.defer}), pas un {@code throw} synchrone.
 *
 * <h2>Logo, banniere et galerie sont signes, fail-open</h2>
 *
 * media-service signe les liens pour quinze minutes ; une panne rend une carte
 * vide et l'image devient simplement nulle — une vitrine sans logo vaut mieux
 * qu'une vitrine en panne.
 */
@Service
public class MarqueServiceImpl implements IMarqueService {

    /** Au plus huit affiches : une vitrine n'est pas un album (comme la boutique). */
    private static final int MAX_AFFICHES = 8;

    private final MarqueRepository marques;
    private final MarqueImageRepository galerie;
    private final ClientMedia media;

    public MarqueServiceImpl(MarqueRepository marques, MarqueImageRepository galerie,
                             ClientMedia media) {
        this.marques = marques;
        this.galerie = galerie;
        this.media = media;
    }

    @Override
    public Flux<MarqueResponse> actives() {
        // On collecte la liste pour signer TOUS les logos/bannieres en UN appel a
        // media-service, comme la liste des boutiques : une signature par marque
        // ferait autant d'allers-retours que de marques.
        return marques.actives()
                .map(MarqueServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Flux<MarqueResponse> toutes() {
        return marques.toutes()
                .map(MarqueServiceImpl::versReponse)
                .collectList()
                .flatMapMany(liste -> signer(liste).flatMapMany(Flux::fromIterable));
    }

    @Override
    public Mono<MarqueResponse> vitrine(UUID marqueId) {
        return marques.findById(marqueId)
                .map(MarqueServiceImpl::versReponse)
                .flatMap(this::signerUn)
                // La galerie d'affiches n'est chargee que pour la vitrine d'UNE
                // marque (pas la liste), et signee dans la foulee.
                .flatMap(r -> avecGalerieSignee(r, marqueId))
                .switchIfEmpty(Mono.error(MarketException.introuvable()));
    }

    @Override
    public Mono<MarqueResponse> creer(CreationMarqueRequest demande) {
        return Mono.defer(() -> {
            verifierLiens(demande.videoUrl(), demande.siteWeb(), demande.facebook(),
                    demande.instagram(), demande.whatsapp());
            Marque marque = new Marque();
            // setId() n'est JAMAIS appele : la base produit l'identifiant, et
            // c'est ce qui dit a R2DBC que la ligne est neuve.
            marque.setNom(demande.nom());
            marque.setSlug(slug(demande.nom()));
            appliquerVitrine(marque, demande.histoire(), demande.siteWeb(), demande.facebook(),
                    demande.instagram(), demande.whatsapp(), demande.videoUrl(),
                    demande.logoDocumentId(), demande.banniereDocumentId());
            marque.setActif(Boolean.TRUE);
            marque.setPosition(0);
            return marques.save(marque)
                    .onErrorMap(DataIntegrityViolationException.class, collision ->
                            RefusExplique.etatIncompatible(
                                    "Une marque porte deja l'adresse « " + slug(demande.nom())
                                            + " ». Le slug est unique : renommez la marque."))
                    .map(MarqueServiceImpl::versReponse)
                    .flatMap(this::signerUn);
        });
    }

    @Override
    public Mono<MarqueResponse> modifier(UUID marqueId, MajMarqueRequest demande) {
        return Mono.defer(() -> {
            verifierLiens(demande.videoUrl(), demande.siteWeb(), demande.facebook(),
                    demande.instagram(), demande.whatsapp());
            return marques.findById(marqueId)
                    .switchIfEmpty(Mono.error(MarketException.introuvable()))
                    .flatMap(marque -> {
                        if (demande.nom() != null && !demande.nom().isBlank()) {
                            marque.setNom(demande.nom());
                            // Le SLUG ne change PAS avec le nom : une URL publiee
                            // et indexee ne doit pas mourir sur une correction.
                        }
                        appliquerVitrine(marque, demande.histoire(), demande.siteWeb(),
                                demande.facebook(), demande.instagram(), demande.whatsapp(),
                                demande.videoUrl(), demande.logoDocumentId(),
                                demande.banniereDocumentId());
                        return marques.save(marque);
                    })
                    .map(MarqueServiceImpl::versReponse)
                    .flatMap(this::signerUn);
        });
    }

    @Override
    public Mono<Void> supprimer(UUID marqueId) {
        return marques.findById(marqueId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                // La galerie n'a pas de contrainte de cle etrangere (comme
                // boutique_image) : on efface ses lignes AVANT de supprimer la
                // marque, pour ne pas laisser d'orphelines. Les articles, eux,
                // perdent leur marque par ON DELETE SET NULL.
                .flatMap(marque -> galerie.deleteByMarqueId(marqueId)
                        .then(marques.delete(marque)));
    }

    @Override
    public Mono<MarqueResponse> definirActif(UUID marqueId, boolean actif) {
        return marques.findById(marqueId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(marque -> {
                    marque.setActif(actif);
                    return marques.save(marque);
                })
                .map(MarqueServiceImpl::versReponse)
                .flatMap(this::signerUn);
    }

    @Override
    public Mono<MarqueResponse> remplacerGalerie(UUID marqueId, List<String> documentIds) {
        List<String> ids = documentIds == null ? List.of() : documentIds;
        if (ids.size() > MAX_AFFICHES) {
            return Mono.error(RefusExplique.demandeInvalide("Huit affiches au maximum."));
        }
        return marques.findById(marqueId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                // Remplacement COMPLET : l'ecran rend l'etat voulu, ordre compris.
                .flatMap(marque -> galerie.deleteByMarqueId(marque.getId())
                        .thenMany(Flux.fromIterable(ids).index())
                        .map(paire -> {
                            MarqueImage img = new MarqueImage();
                            img.setMarqueId(marque.getId());
                            img.setDocumentId(paire.getT2());
                            img.setOrdre(paire.getT1().intValue());
                            return img;
                        })
                        .collectList()
                        .flatMapMany(galerie::saveAll)
                        .then(Mono.just(marque)))
                .map(MarqueServiceImpl::versReponse)
                .flatMap(this::signerUn)
                .flatMap(r -> avecGalerieSignee(r, marqueId));
    }

    // ================================================================
    // SIGNATURE DES IMAGES (groupee, fail-open)
    // ================================================================

    /** Signe le logo et la banniere d'une seule marque. */
    private Mono<MarqueResponse> signerUn(MarqueResponse marque) {
        return signer(List.of(marque)).map(liste -> liste.get(0));
    }

    /** Signe logo et banniere de toute une liste, en UN appel a media-service. */
    private Mono<List<MarqueResponse>> signer(List<MarqueResponse> liste) {
        if (liste.isEmpty()) {
            return Mono.just(liste);
        }
        List<String> identifiants = liste.stream()
                .flatMap(m -> Stream.of(m.logoDocumentId(), m.banniereDocumentId()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (identifiants.isEmpty()) {
            return Mono.just(liste);
        }
        return media.liensSignes(identifiants).map(liens -> liste.stream()
                .map(m -> m.avecImages(
                        m.logoDocumentId() == null ? null : liens.get(m.logoDocumentId()),
                        m.banniereDocumentId() == null ? null : liens.get(m.banniereDocumentId())))
                .toList());
    }

    /** Charge la galerie d'affiches et pose ses liens signes (un seul appel, fail-open). */
    private Mono<MarqueResponse> avecGalerieSignee(MarqueResponse r, UUID marqueId) {
        return galerie.findByMarqueIdOrderByOrdreAsc(marqueId)
                .map(MarqueImage::getDocumentId)
                .collectList()
                .flatMap(ids -> {
                    if (ids.isEmpty()) {
                        return Mono.just(r);
                    }
                    return media.liensSignes(ids).map(liens -> r.avecGalerie(ids.stream()
                            .map(d -> new ImageVitrineResponse(d, liens.get(d)))
                            .toList()));
                });
    }

    // ================================================================
    // AIDES
    // ================================================================

    private static MarqueResponse versReponse(Marque m) {
        return new MarqueResponse(m.getId(), m.getNom(), m.getSlug(),
                m.getLogoDocumentId(), m.getBanniereDocumentId(),
                // logoUrl / banniereUrl poses apres coup par la signature.
                null, null,
                m.getHistoire(), m.getSiteWeb(), m.getFacebook(), m.getInstagram(),
                m.getWhatsapp(), m.getVideoUrl(),
                // Galerie vide ici : chargee et signee pour la vitrine d'UNE marque.
                List.of(), m.getActif(), m.getPosition());
    }

    /** Pose les champs de vitrine. Une chaine vide/blanche devient {@code null}. */
    private static void appliquerVitrine(Marque marque, String histoire, String siteWeb,
                                         String facebook, String instagram, String whatsapp,
                                         String videoUrl, String logoDocumentId,
                                         String banniereDocumentId) {
        marque.setHistoire(vide(histoire));
        marque.setSiteWeb(vide(siteWeb));
        marque.setFacebook(vide(facebook));
        marque.setInstagram(vide(instagram));
        marque.setWhatsapp(vide(whatsapp));
        marque.setVideoUrl(vide(videoUrl));
        marque.setLogoDocumentId(vide(logoDocumentId));
        marque.setBanniereDocumentId(vide(banniereDocumentId));
    }

    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    /**
     * Le slug d'un nom. Accents retires par decomposition Unicode (une table de
     * correspondance oublie toujours une langue, et ce marche sert plusieurs pays).
     */
    static String slug(String nom) {
        String sansAccent = Normalizer.normalize(nom, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        String propre = sansAccent.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        return propre.isEmpty() ? "marque" : propre;
    }

    // --- Validation stricte des liens, repliquee de BoutiqueServiceImpl ---

    private static final Set<String> HOTES_VIDEO = Set.of(
            "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be",
            "vimeo.com", "www.vimeo.com", "player.vimeo.com");
    private static final Set<String> HOTES_FACEBOOK = Set.of(
            "facebook.com", "www.facebook.com", "m.facebook.com", "fb.com", "www.fb.com");
    private static final Set<String> HOTES_INSTAGRAM = Set.of(
            "instagram.com", "www.instagram.com");

    private static void verifierLiens(String videoUrl, String siteWeb, String facebook,
                                      String instagram, String whatsapp) {
        verifierUrl(videoUrl, HOTES_VIDEO, true,
                "La video doit etre un lien YouTube ou Vimeo");
        verifierUrl(siteWeb, null, false, "Le site web doit etre un lien http(s) valide");
        verifierUrl(facebook, HOTES_FACEBOOK, false, "Le lien Facebook est invalide");
        verifierUrl(instagram, HOTES_INSTAGRAM, false, "Le lien Instagram est invalide");
        verifierWhatsapp(whatsapp);
    }

    /**
     * Verifie un lien rendu PUBLIQUEMENT. On parse l'URL et on compare l'HOTE
     * EXACT a une liste blanche — jamais un {@code contains()}. Le schema doit
     * etre http(s). {@code hotesAutorises} nul = n'importe quel hote http(s).
     * Nul/vide est accepte (champ non renseigne).
     */
    private static void verifierUrl(String url, Set<String> hotesAutorises,
                                    boolean httpsSeul, String message) {
        if (url == null || url.isBlank()) {
            return;
        }
        URI uri;
        try {
            uri = new URI(url.trim());
        } catch (URISyntaxException e) {
            throw RefusExplique.demandeInvalide(message);
        }
        String schema = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean schemaOk = httpsSeul ? schema.equals("https") : schema.equals("http") || schema.equals("https");
        if (!schemaOk || uri.getHost() == null) {
            throw RefusExplique.demandeInvalide(message);
        }
        if (hotesAutorises != null) {
            String hote = uri.getHost().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
            if (!hotesAutorises.contains(hote)) {
                throw RefusExplique.demandeInvalide(message);
            }
        }
    }

    /** Un numero WhatsApp : chiffres, espaces, un + optionnel. Nul/vide accepte. */
    private static void verifierWhatsapp(String whatsapp) {
        if (whatsapp == null || whatsapp.isBlank()) {
            return;
        }
        if (!whatsapp.trim().matches("\\+?[0-9 ]{6,20}")) {
            throw RefusExplique.demandeInvalide("Le numero WhatsApp est invalide");
        }
    }
}
