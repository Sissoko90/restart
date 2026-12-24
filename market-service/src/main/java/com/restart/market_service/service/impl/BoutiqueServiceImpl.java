package com.restart.market_service.service.impl;

import com.restart.market_service.cache.CacheDePortee;
import com.restart.market_service.client.ClientDelivery;
import com.restart.market_service.client.ClientMedia;
import com.restart.market_service.client.ClientProfilUtilisateur;
import com.restart.market_service.dto.request.CreationBoutiqueRequest;
import com.restart.market_service.dto.request.PieceJustificativeRequest;
import com.restart.market_service.dto.response.BoutiqueResponse;
import com.restart.market_service.dto.response.PageResponse;
import com.restart.market_service.entities.Boutique;
import com.restart.market_service.entities.BoutiqueDocument;
import com.restart.market_service.enums.StatutBoutique;
import com.restart.market_service.exception.MarketException;
import com.restart.market_service.exception.RefusExplique;
import com.restart.market_service.mapper.MarketMapper;
import com.restart.market_service.repository.BoutiqueDocumentRepository;
import com.restart.market_service.repository.BoutiqueRepository;
import com.restart.market_service.repository.ProduitRepository;
import com.restart.market_service.service.IBoutiqueService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Objects;
import java.util.UUID;

/**
 * Le cycle de vie d'une boutique.
 *
 * <h2>Le pays vient de user-service, et son absence REFUSE l'ouverture</h2>
 *
 * Sans pays, un produit ne serait visible de personne : la clause de
 * visibilite compare {@code p.pays = :pays} pour tout particulier. Ouvrir une
 * boutique sans pays creerait donc une vitrine dont rien ne sortirait jamais,
 * sans que son proprietaire comprenne pourquoi.
 *
 * <p>Le refus dit quoi faire — completer son profil — au lieu de laisser
 * deviner.
 */
@Service
public class BoutiqueServiceImpl implements IBoutiqueService {

    private static final Logger log = LoggerFactory.getLogger(BoutiqueServiceImpl.class);

    /**
     * Version COURANTE des CGV + politique de vente de SanKadi.
     *
     * <p>C'est l'ancre de la preuve de consentement : le client doit renvoyer
     * exactement cette valeur (celle du texte qu'il a affiche). La changer quand le
     * texte evolue force une nouvelle acceptation. Le FRONTEND porte la meme
     * constante (src/data/conditionsVente.ts) — les deux doivent rester alignes.
     */
    static final String VERSION_CONDITIONS = "2026-12-11";

    private final BoutiqueRepository boutiques;
    private final BoutiqueDocumentRepository pieces;
    private final ProduitRepository produits;
    private final ClientProfilUtilisateur profils;
    private final ClientMedia media;
    private final ClientDelivery delivery;
    private final CacheDePortee cache;
    private final PublicateurDeNotificationMarket notifications;
    private final com.restart.market_service.repository.BoutiqueImageRepository galerie;

    public BoutiqueServiceImpl(BoutiqueRepository boutiques,
                               BoutiqueDocumentRepository pieces,
                               ProduitRepository produits,
                               ClientProfilUtilisateur profils,
                               ClientMedia media,
                               ClientDelivery delivery,
                               CacheDePortee cache,
                               PublicateurDeNotificationMarket notifications,
                               com.restart.market_service.repository.BoutiqueImageRepository galerie) {
        this.boutiques = boutiques;
        this.pieces = pieces;
        this.produits = produits;
        this.profils = profils;
        this.media = media;
        this.delivery = delivery;
        this.cache = cache;
        this.notifications = notifications;
        this.galerie = galerie;
    }

    @Override
    public Mono<BoutiqueResponse> ouvrir(String authUserId, CreationBoutiqueRequest demande) {
        return boutiques.findByAuthUserId(authUserId)
                .flatMap(existante -> Mono.<BoutiqueResponse>error(RefusExplique.etatIncompatible(
                        "Ce compte tient deja une boutique. Modifiez-la au lieu d'en ouvrir "
                                + "une seconde.")))
                .switchIfEmpty(Mono.defer(() -> creer(authUserId, demande)));
    }

    private Mono<BoutiqueResponse> creer(String authUserId, CreationBoutiqueRequest demande) {
        // CONSENTEMENT OBLIGATOIRE : on n'ouvre pas une boutique sans acceptation
        // EXPLICITE des CGV + politique de SanKadi, dans leur version COURANTE. Le
        // client envoie la version qu'il a affichee ; si elle ne correspond pas
        // (absente, ou texte perime), on refuse — l'utilisateur doit lire et
        // accepter la version en vigueur. La preuve (version + horodatage) est
        // ensuite ecrite sur la boutique, cf. plus bas.
        if (!VERSION_CONDITIONS.equals(demande.conditionsVersion())) {
            return Mono.error(RefusExplique.etatIncompatible(
                    "Vous devez lire et accepter les Conditions generales de vente et la "
                            + "politique de SanKadi pour ouvrir une boutique."));
        }
        // GARDE-FOU BIDIRECTIONNEL : un partenaire logistique n'ouvre pas de
        // boutique (et le symétrique — un compte boutique ne devient pas
        // partenaire — est gardé par delivery au dépôt d'adhésion). L'autorité est
        // le serveur : on demande à delivery si ce compte tient déjà une adhésion
        // partenaire vivante. delivery injoignable → 503 (fail-closed, cf.
        // ClientDelivery) ; delivery non configuré → garde-fou inactif (ne bloque
        // pas l'ouverture).
        return delivery.estPartenaireLogistique(authUserId).flatMap(estPartenaire -> {
            if (Boolean.TRUE.equals(estPartenaire)) {
                return Mono.<BoutiqueResponse>error(RefusExplique.etatIncompatible(
                        "Ce compte est un partenaire logistique. Un partenaire logistique ne "
                                + "peut pas ouvrir de boutique."));
            }
        // PIÈCES OBLIGATOIRES : on n'ouvre pas une boutique tant que les pièces
        // exigées pour devenir vendeur (NIF, RCCM, et toute pièce marquée
        // obligatoire pour MERCHANT) ne sont pas DÉPOSÉES. La liste vient de
        // media-service (statutVendeur), jamais codée en dur ici : ajouter une
        // pièce obligatoire côté media l'impose automatiquement ici. L'approbation
        // se fait ensuite, pendant la modération (la boutique naît EN_ATTENTE).
        return media.statutVendeur(authUserId).flatMap(st -> {
            if (!st.pret()) {
                String manquantes = st.pieces().stream()
                        .filter(p -> !p.soumise())
                        .map(ClientMedia.StatutVendeur.Piece::libelle)
                        .collect(java.util.stream.Collectors.joining(", "));
                return Mono.<BoutiqueResponse>error(RefusExplique.etatIncompatible(
                        "Pour ouvrir une boutique, deposez d'abord les pieces obligatoires : "
                                + (manquantes.isBlank() ? "NIF et RCCM" : manquantes) + "."));
            }
            return profils.pour(authUserId)
                // flatMap + justOrEmpty, et NON map.
                //
                // Dans Reactor, un `map` dont la fonction rend null leve une
                // NullPointerException — « The mapper returned a null value » —
                // au lieu de produire un signal vide. Le `switchIfEmpty`
                // ci-dessous n'etait donc jamais atteint, et un compte sans
                // pays recevait un 500 au lieu du refus explique qui lui dit
                // quoi faire. Mesure du 2026-11-12.
                .flatMap(profil -> Mono.justOrEmpty(profil.pays()))
                .switchIfEmpty(Mono.error(RefusExplique.etatIncompatible(
                        "Votre pays n'est pas renseigne. Completez votre profil avant "
                                + "d'ouvrir une boutique : c'est lui qui determine a qui "
                                + "vos produits seront visibles.")))
                .flatMap(pays -> {
                    Boutique boutique = new Boutique();
                    // setId() n'est JAMAIS appele : la base produit
                    // l'identifiant, et c'est ce qui dit a R2DBC que la ligne
                    // est neuve. Un identifiant deja pose ferait emettre un
                    // UPDATE pour une ligne jamais inseree.
                    boutique.setAuthUserId(authUserId);
                    appliquer(boutique, demande);
                    boutique.setPays(pays);
                    boutique.setStatut(StatutBoutique.EN_ATTENTE);
                    // Preuve du consentement : version acceptee + horodatage.
                    boutique.setConditionsVersion(VERSION_CONDITIONS);
                    boutique.setConditionsAccepteesLe(java.time.LocalDateTime.now());
                    return boutiques.save(boutique);
                })
                .doOnNext(creee -> log.info("Boutique {} ouverte, en attente de moderation",
                        creee.getId()))
                // Prévient les ADMINS qu'une boutique attend la modération
                // (in-app + e-mail). Best-effort : n'interrompt pas l'ouverture.
                .flatMap(creee -> notifications.diffuserAuxAdmins(
                                "admin.boutique-a-moderer",
                                java.util.Map.of("boutique", creee.getNom() == null ? "" : creee.getNom()))
                        .thenReturn(creee))
                .map(MarketMapper::versReponse);
        });
        });
    }

    @Override
    public Mono<BoutiqueResponse> mienne(String authUserId) {
        return boutiques.findByAuthUserId(authUserId)
                .map(MarketMapper::versReponse)
                .flatMap(r -> ImagesBoutique.signer(media, r))
                // Le proprietaire voit sa galerie dans ses reglages : on la
                // charge et la signe ici aussi (comme la vitrine publique).
                .flatMap(r -> avecGalerieSignee(r, r.id()))
                .switchIfEmpty(Mono.error(MarketException.introuvable()));
    }

    @Override
    public Mono<BoutiqueResponse> mettreAJourImages(String authUserId,
                                                    com.restart.market_service.dto.request.ImagesBoutiqueRequest demande) {
        // Les images seules : pas de validation de description, pas de
        // re-modération (seules RCCM/NIF la déclenchent). On persiste tout de
        // suite — l'image vue à l'écran est désormais vraiment enregistrée.
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> {
                    boutique.setLogoDocumentId(demande.logoDocumentId());
                    boutique.setCouvertureDocumentId(demande.couvertureDocumentId());
                    return boutiques.save(boutique);
                })
                .map(MarketMapper::versReponse)
                .flatMap(r -> ImagesBoutique.signer(media, r));
    }

    @Override
    public Mono<BoutiqueResponse> mettreAJourVitrine(
            String authUserId,
            com.restart.market_service.dto.request.VitrineBoutiqueRequest demande) {
        // Identite de vitrine : persistee aussitot, SANS re-moderation (comme le
        // logo). Rien du dossier administratif n'est touche.
        //
        // VALIDATION STRICTE DES LIENS. Ces champs sont rendus PUBLIQUEMENT : la
        // video en iframe, les reseaux en <a href>. Un schema javascript: ou un
        // hote maquille (evil.com/#youtube.com) serait un XSS stocke. On exige
        // donc http(s) et un hote EXACT en liste blanche (jamais un contains()).
        //
        // Mono.defer : la validation leve une erreur REACTIVE (Mono.error), pas un
        // throw synchrone depuis une methode qui rend un Mono.
        return Mono.defer(() -> {
            verifierUrl(demande.videoUrl(), HOTES_VIDEO, true,
                    "La video doit etre un lien YouTube ou Vimeo");
            verifierUrl(demande.siteWeb(), null, false, "Le site web doit etre un lien http(s) valide");
            verifierUrl(demande.facebook(), HOTES_FACEBOOK, false, "Le lien Facebook est invalide");
            verifierUrl(demande.instagram(), HOTES_INSTAGRAM, false, "Le lien Instagram est invalide");
            verifierWhatsapp(demande.whatsapp());
            return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> {
                    boutique.setHistoire(vide(demande.histoire()));
                    boutique.setSiteWeb(vide(demande.siteWeb()));
                    boutique.setFacebook(vide(demande.facebook()));
                    boutique.setInstagram(vide(demande.instagram()));
                    boutique.setWhatsapp(vide(demande.whatsapp()));
                    boutique.setVideoUrl(vide(demande.videoUrl()));
                    return boutiques.save(boutique);
                })
                .map(MarketMapper::versReponse)
                .flatMap(r -> ImagesBoutique.signer(media, r))
                .flatMap(r -> avecGalerieSignee(r, r.id()));
        });
    }

    @Override
    public Mono<BoutiqueResponse> mettreAJourPosition(
            String authUserId,
            com.restart.market_service.dto.request.PositionBoutiqueRequest demande) {
        // Position de la boutique : persistee aussitot, SANS re-moderation (comme
        // le logo ou l'identite de vitrine). Les bornes lat/lng sont deja validees
        // par @DecimalMin/@DecimalMax sur la requete ; ici, on se contente de poser
        // le point. C'est l'origine du calcul de frais par distance.
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> {
                    boutique.setLatitude(demande.latitude());
                    boutique.setLongitude(demande.longitude());
                    return boutiques.save(boutique);
                })
                .map(MarketMapper::versReponse)
                .flatMap(r -> ImagesBoutique.signer(media, r))
                .flatMap(r -> avecGalerieSignee(r, r.id()));
    }

    @Override
    public Mono<BoutiqueResponse> mettreAJourGalerie(
            String authUserId,
            com.restart.market_service.dto.request.GalerieBoutiqueRequest demande) {
        java.util.List<String> ids = demande.documentIds() == null
                ? java.util.List.of()
                : demande.documentIds();
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                // Remplacement COMPLET (comme la galerie d'un produit) : l'ecran
                // rend l'etat voulu, ordre compris. On efface puis on reecrit.
                .flatMap(boutique -> galerie.deleteByBoutiqueId(boutique.getId())
                        .thenMany(Flux.fromIterable(ids).index())
                        .map(paire -> {
                            com.restart.market_service.entities.BoutiqueImage img =
                                    new com.restart.market_service.entities.BoutiqueImage();
                            img.setBoutiqueId(boutique.getId());
                            img.setDocumentId(paire.getT2());
                            img.setOrdre(paire.getT1().intValue());
                            return img;
                        })
                        .collectList()
                        .flatMapMany(galerie::saveAll)
                        .then(Mono.just(boutique)))
                .map(MarketMapper::versReponse)
                .flatMap(r -> ImagesBoutique.signer(media, r))
                .flatMap(r -> avecGalerieSignee(r, r.id()));
    }

    /** Une chaine vide/blanche devient {@code null} (pas de « valeur vide » en base). */
    private static String vide(String valeur) {
        return valeur == null || valeur.isBlank() ? null : valeur.trim();
    }

    private static final java.util.Set<String> HOTES_VIDEO = java.util.Set.of(
            "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be",
            "vimeo.com", "www.vimeo.com", "player.vimeo.com");
    private static final java.util.Set<String> HOTES_FACEBOOK = java.util.Set.of(
            "facebook.com", "www.facebook.com", "m.facebook.com", "fb.com", "www.fb.com");
    private static final java.util.Set<String> HOTES_INSTAGRAM = java.util.Set.of(
            "instagram.com", "www.instagram.com");

    /**
     * Verifie un lien rendu PUBLIQUEMENT (video en iframe, reseau en lien).
     *
     * <p>On parse l'URL et on compare l'HOTE EXACT a une liste blanche — jamais
     * un {@code contains()}, qui laisserait passer {@code evil.com/#youtube.com}.
     * Le schema doit etre http(s) : un {@code javascript:} serait un XSS stocke.
     * {@code hotesAutorises} nul = n'importe quel hote http(s) (cas du site web).
     * Nul/vide est accepte (champ non renseigne).
     */
    private static void verifierUrl(String url, java.util.Set<String> hotesAutorises,
                                    boolean httpsSeul, String message) {
        if (url == null || url.isBlank()) {
            return;
        }
        java.net.URI uri;
        try {
            uri = new java.net.URI(url.trim());
        } catch (java.net.URISyntaxException e) {
            throw RefusExplique.demandeInvalide(message);
        }
        String schema = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        boolean schemaOk = httpsSeul ? schema.equals("https") : schema.equals("http") || schema.equals("https");
        if (!schemaOk || uri.getHost() == null) {
            throw RefusExplique.demandeInvalide(message);
        }
        if (hotesAutorises != null) {
            String hote = uri.getHost().toLowerCase(java.util.Locale.ROOT).replaceAll("\\.$", "");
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

    @Override
    public Mono<BoutiqueResponse> modifier(String authUserId, CreationBoutiqueRequest demande) {
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> {
                    if (boutique.getStatut() == StatutBoutique.SUSPENDUE) {
                        return Mono.<Boutique>error(RefusExplique.etatIncompatible(
                                "Cette boutique est suspendue. Contactez la moderation "
                                        + "avant toute modification."));
                    }
                    boolean piecesChangees =
                            !Objects.equals(boutique.getRccm(), demande.rccm())
                            || !Objects.equals(boutique.getNif(), demande.nif());
                    appliquer(boutique, demande);

                    // Changer le RCCM ou le NIF d'une boutique approuvee la
                    // renvoie en moderation : ce sont les pieces sur
                    // lesquelles la validation a porte. Sans cette regle, il
                    // suffirait de faire valider un dossier anodin puis de le
                    // remplacer.
                    if (piecesChangees && boutique.getStatut() == StatutBoutique.APPROUVEE) {
                        boutique.setStatut(StatutBoutique.EN_ATTENTE);
                        boutique.setMotifDecision(null);
                        log.info("Boutique {} renvoyee en moderation : RCCM ou NIF modifie",
                                boutique.getId());
                        return boutiques.save(boutique)
                                .flatMap(sauvee -> cache.evincer(authUserId)
                                        .thenReturn(sauvee));
                    }
                    return boutiques.save(boutique);
                })
                .flatMap(sauvee -> rattraperLePays(authUserId, sauvee))
                .map(MarketMapper::versReponse);
    }

    /**
     * Aligne le pays de la boutique sur celui du profil, et le PROPAGE.
     *
     * <h3>Pourquoi cette methode existe</h3>
     *
     * {@code propagerLePays} etait ecrite et n'avait AUCUN appelant. Le pays
     * est recopie depuis user-service a la creation de la boutique, puis plus
     * jamais relu : un vendeur qui demenage gardait indefiniment le pays de son
     * inscription, et ses articles restaient visibles du mauvais public.
     *
     * <h3>Pourquoi ICI, et pas a la resolution de portee</h3>
     *
     * La portee se calcule sur le chemin de CHAQUE requete de catalogue. Y
     * detecter une divergence ajouterait une comparaison et, le jour ou elle
     * diverge, deux ecritures — sur l'ecran le plus consulte du service.
     *
     * <p>La modification de la boutique est le moment naturel : le vendeur est
     * en train d'editer son dossier. La limite est assumee et elle est ecrite :
     * un vendeur qui demenage sans jamais rouvrir son dossier garde l'ancien
     * pays. Un releve periodique le rattraperait, et ce n'est pas encore
     * justifie.
     *
     * <h3>Cela ne renvoie PAS en moderation</h3>
     *
     * Contrairement au RCCM, le pays n'est pas une piece a verifier : il vient
     * de user-service, qui fait foi. Renvoyer en moderation ferait repasser un
     * dossier valide devant une equipe qui n'aurait rien a y examiner.
     *
     * <p>Le cache de portee est en revanche EVINCE : le pays du vendeur change
     * aussi ce que lui-meme voit du catalogue.
     *
     * <h3>Un profil injoignable ne touche a rien</h3>
     *
     * {@code pays()} rend alors nul, et la boutique garde sa valeur. Ecraser le
     * pays par nul rendrait les articles invisibles de tous — une panne de
     * user-service viderait les vitrines.
     */
    private Mono<Boutique> rattraperLePays(String authUserId, Boutique boutique) {
        return profils.pour(authUserId)
                .flatMap(profil -> Mono.justOrEmpty(profil.pays()))
                .filter(pays -> !pays.equals(boutique.getPays()))
                .flatMap(nouveauPays -> {
                    String ancien = boutique.getPays();
                    boutique.setPays(nouveauPays);
                    log.info("Boutique {} : pays {} -> {}, propagation aux articles",
                            boutique.getId(), ancien, nouveauPays);
                    return boutiques.save(boutique)
                            .flatMap(sauvee -> produits
                                    .propagerLePays(sauvee.getId(), nouveauPays)
                                    .then(cache.evincer(authUserId))
                                    .thenReturn(sauvee));
                })
                .defaultIfEmpty(boutique);
    }

    @Override
    public Mono<Void> rattacherUnePiece(String authUserId, PieceJustificativeRequest demande) {
        return boutiques.findByAuthUserId(authUserId)
                .switchIfEmpty(Mono.error(MarketException.introuvable()))
                .flatMap(boutique -> {
                    BoutiqueDocument piece = new BoutiqueDocument();
                    piece.setBoutiqueId(boutique.getId());
                    piece.setType(demande.type());
                    piece.setDocumentId(demande.documentId());
                    return pieces.save(piece)
                            // Une piece ajoutee a une boutique APPROUVEE la
                            // renvoie en moderation, pour la meme raison que le
                            // RCCM : le dossier valide n'est plus celui qui a
                            // ete valide.
                            .then(Mono.defer(() -> {
                                if (boutique.getStatut() != StatutBoutique.APPROUVEE) {
                                    return Mono.empty();
                                }
                                boutique.setStatut(StatutBoutique.EN_ATTENTE);
                                return boutiques.save(boutique)
                                        .then(cache.evincer(authUserId));
                            }));
                })
                .then();
    }

    @Override
    public Mono<BoutiqueResponse> vitrine(UUID boutiqueId) {
        return boutiques.parIdentifiantSiApprouvee(boutiqueId)
                .map(MarketMapper::versReponse)
                .map(BoutiqueResponse::publique)
                .flatMap(r -> ImagesBoutique.signer(media, r))
                // La galerie d'affiches n'est chargee que pour la vitrine d'UNE
                // boutique (pas la liste), et signee dans la foulee.
                .flatMap(r -> avecGalerieSignee(r, boutiqueId))
                // Une boutique en attente, rejetee ou suspendue est
                // INTROUVABLE pour un visiteur, et non « interdite » : un 403
                // confirmerait qu'elle existe.
                .switchIfEmpty(Mono.error(MarketException.introuvable()));
    }

    /**
     * Charge la galerie d'affiches de la boutique et pose ses liens signes.
     *
     * <p>Un seul appel media (comme le logo/la couverture), fail-open : si
     * media ne repond pas, les entrees gardent leur {@code documentId} mais une
     * URL nulle, et l'affichage saute l'image. Aucune galerie → reponse inchangee.
     */
    private Mono<BoutiqueResponse> avecGalerieSignee(BoutiqueResponse r, UUID boutiqueId) {
        return galerie.findByBoutiqueIdOrderByOrdreAsc(boutiqueId)
                .map(com.restart.market_service.entities.BoutiqueImage::getDocumentId)
                .collectList()
                .flatMap(ids -> {
                    if (ids.isEmpty()) {
                        return Mono.just(r);
                    }
                    return media.liensSignes(ids).map(liens -> r.avecGalerie(ids.stream()
                            .map(d -> new com.restart.market_service.dto.response.ImageVitrineResponse(
                                    d, liens.get(d)))
                            .toList()));
                });
    }

    @Override
    public Mono<PageResponse<BoutiqueResponse>> lesBoutiques(int page, int taille) {
        // La liste et son total portent le MEME critere (statut = APPROUVEE),
        // sans quoi le total annoncerait des pages de boutiques invisibles.
        return boutiques.approuvees(taille, page * taille)
                .map(MarketMapper::versReponse)
                .map(BoutiqueResponse::publique)
                .collectList()
                .flatMap(liste -> ImagesBoutique.signer(media, liste))
                .zipWith(boutiques.compterApprouvees())
                .map(t -> PageResponse.de(t.getT1(), t.getT2(), page, taille));
    }

    @Override
    public Flux<BoutiqueResponse> aModerer(int page, int taille) {
        return boutiques.aModerer(taille, page * taille).map(MarketMapper::versReponse);
    }

    /** Les champs que le proprietaire gouverne. Ni le pays, ni le statut. */
    private void appliquer(Boutique boutique, CreationBoutiqueRequest demande) {
        boutique.setNom(demande.nom());
        boutique.setDescription(demande.description());
        boutique.setRccm(demande.rccm());
        boutique.setNif(demande.nif());
        boutique.setVille(demande.ville());
        boutique.setAdresse(demande.adresse());
        boutique.setTelephone(demande.telephone());
        boutique.setEmail(demande.email());
        // Logo et couverture : changer une image ne renvoie PAS en moderation
        // (seules les pieces RCCM/NIF le font, cf. modifier). L'interface renvoie
        // l'identifiant courant si elle ne change pas l'image, sinon le nouveau,
        // ou null pour la retirer.
        boutique.setLogoDocumentId(demande.logoDocumentId());
        boutique.setCouvertureDocumentId(demande.couvertureDocumentId());
    }
}
