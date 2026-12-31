package com.restart.geo_service.service;

import com.restart.geo_service.dto.response.AdresseSuggereeResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Géocodage d'adresse (autocomplétion), par un PROXY côté serveur.
 *
 * <h2>Pourquoi geo-service appelle le géocodeur, et non le navigateur</h2>
 *
 * Trois raisons qui tiennent dans la durée :
 * <ul>
 *   <li>le socle frontend n'a qu'UN appelant réseau (la passerelle) : un appel
 *       direct du navigateur à un service tiers le contournerait ;</li>
 *   <li>pour un fournisseur à clé (MapTiler, Google), la clé reste ICI, au
 *       serveur — jamais dans le bundle navigateur, où elle serait publique et
 *       abusable. Changer de fournisseur devient une config backend, sans toucher
 *       au frontend ;</li>
 *   <li>on peut mettre en cache, et plus tard mêler ces résultats à notre propre
 *       jeu d'adresses panafricain.</li>
 * </ul>
 *
 * <h2>Le géocodage N'EST PAS sur le chemin de l'argent</h2>
 *
 * Il assiste la saisie de l'adresse. S'il échoue (tiers indisponible, délai
 * dépassé), on rend une liste VIDE et l'utilisateur pose son point à la main —
 * le flux qui existait avant la recherche. On ne bloque donc jamais le passage
 * en caisse sur une panne de géocodage, et l'appel est borné par un délai court.
 *
 * <h2>Fournisseur configurable, à chaud</h2>
 *
 * {@code geocodage.fournisseur} choisit l'analyseur : {@code photon} (OSM, sans
 * clé, défaut), {@code maptiler} ou {@code google} (clé au serveur). Les trois
 * analyseurs sont écrits ici — basculer ne demande aucun code neuf. Le bean est
 * {@code @RefreshScope} : {@code POST /actuator/refresh} (ADMIN) applique le
 * changement sans redémarrage (voir {@code RechargementAChaud}). Si une clé
 * requise manque, on REVIENT à Photon en journalisant : la recherche ne casse
 * jamais sur une config incomplète.
 */
@Service
@RefreshScope
public class ServiceGeocodage {

    private static final Logger log = LoggerFactory.getLogger(ServiceGeocodage.class);

    private final WebClient webClient;
    private final String fournisseur;
    private final String urlPhoton;
    private final String maptilerCle;
    private final String googleCle;
    private final int limite;
    private final Duration delai;
    private final Duration ttlCache;
    private final int tailleMaxCache;

    private final Map<String, Entree> cache = new ConcurrentHashMap<>();

    public ServiceGeocodage(
            @Value("${geocodage.fournisseur:photon}") String fournisseur,
            @Value("${geocodage.photon-url:https://photon.komoot.io/api}") String urlPhoton,
            @Value("${geocodage.maptiler-cle:}") String maptilerCle,
            @Value("${geocodage.google-cle:}") String googleCle,
            @Value("${geocodage.limite:6}") int limite,
            @Value("${geocodage.timeout-seconds:4}") long delaiSecondes,
            @Value("${geocodage.cache-ttl-minutes:30}") long ttlMinutes,
            @Value("${geocodage.cache-taille-max:1000}") int tailleMaxCache) {
        // On construit le WebClient en propre (geo-service n'expose pas de bean
        // WebClient.Builder, contrairement à order-service) : ce client n'appelle
        // qu'un tiers public hors passerelle, aucune raison de dépendre d'un bean.
        // User-Agent GÉNÉRIQUE, sans nom de projet : on ne révèle rien d'identifiant
        // au service tiers (politique de confidentialité du dépôt).
        this.webClient = WebClient.builder()
                .defaultHeader("User-Agent", "DeliveryGeocoder/1.0")
                .build();
        this.fournisseur = fournisseur == null ? "photon" : fournisseur.trim().toLowerCase();
        this.urlPhoton = urlPhoton;
        this.maptilerCle = maptilerCle == null ? "" : maptilerCle.trim();
        this.googleCle = googleCle == null ? "" : googleCle.trim();
        this.limite = limite;
        this.delai = Duration.ofSeconds(delaiSecondes);
        this.ttlCache = Duration.ofMinutes(ttlMinutes);
        this.tailleMaxCache = tailleMaxCache;
    }

    /** Fournisseur effectif : repli sur Photon si le choix exige une clé absente. */
    private String fournisseurEffectif() {
        if ("maptiler".equals(fournisseur) && maptilerCle.isBlank()) {
            log.warn("geocodage.fournisseur=maptiler mais clé absente : repli sur Photon");
            return "photon";
        }
        if ("google".equals(fournisseur) && googleCle.isBlank()) {
            log.warn("geocodage.fournisseur=google mais clé absente : repli sur Photon");
            return "photon";
        }
        return fournisseur;
    }

    /**
     * Cherche des adresses correspondant à {@code q}.
     *
     * @param q      le texte tapé (au moins 2 caractères utiles)
     * @param pays   ISO alpha-2 : on ne garde que les résultats de ce pays (nul
     *               = pas de filtre)
     * @param biaisLat centre courant de la carte, pour privilégier le voisinage
     * @param biaisLng
     * @param langue langue des libellés (fr par défaut)
     */
    public Mono<List<AdresseSuggereeResponse>> rechercher(
            String q, String pays, Double biaisLat, Double biaisLng, String langue) {
        String requete = q == null ? "" : q.trim();
        if (requete.length() < 2) {
            return Mono.just(List.of());
        }
        String lang = (langue == null || langue.isBlank()) ? "fr" : langue.trim();
        String paysNorm = (pays == null || pays.isBlank()) ? null : pays.trim().toUpperCase();
        String f = fournisseurEffectif();

        String cle = f + '|' + requete.toLowerCase() + '|' + paysNorm + '|' + lang;
        Entree memo = depuisCache(cle);
        if (memo != null) {
            return Mono.just(memo.valeur());
        }

        URI uri = switch (f) {
            case "maptiler" -> uriMaptiler(requete, paysNorm, biaisLat, biaisLng, lang);
            case "google" -> uriGoogle(requete, paysNorm, lang);
            default -> uriPhoton(requete, biaisLat, biaisLng, lang);
        };

        return webClient.get()
                .uri(uri)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .map(racine -> switch (f) {
                    case "maptiler" -> depuisMaptiler(racine, paysNorm);
                    case "google" -> depuisGoogle(racine);
                    default -> depuisPhoton(racine, paysNorm);
                })
                .timeout(delai)
                .doOnNext(liste -> poser(cle, liste))
                .onErrorResume(erreur -> {
                    // Dégradation douce : pas de suggestion, l'utilisateur pose
                    // son point à la main. Jamais une erreur qui bloque la saisie.
                    log.warn("Géocodage indisponible ({} / {}) : aucune suggestion rendue",
                            f, erreur.getClass().getSimpleName());
                    return Mono.just(List.of());
                });
    }

    // ------------------------------------------------------------------
    // Photon (OSM) — FeatureCollection, [lng, lat]
    // ------------------------------------------------------------------

    private URI uriPhoton(String requete, Double biaisLat, Double biaisLng, String lang) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(urlPhoton)
                .queryParam("q", requete)
                .queryParam("lang", lang)
                .queryParam("limit", Math.max(limite, 1));
        if (biaisLat != null && biaisLng != null) {
            b.queryParam("lat", biaisLat).queryParam("lon", biaisLng);
        }
        // encode() et non build(true) : la requete est du TEXTE BRUT saisi par
        // l'utilisateur. build(true) affirme qu'elle est deja encodee ; une
        // espace ou un accent y levait alors une IllegalArgumentException
        // SYNCHRONE, hors de la garde fail-soft du flux reactif — d'ou un 500 au
        // lieu d'une liste vide (pentest 2026-12-31). Meme idiome qu'uriMaptiler.
        return b.encode().build().toUri();
    }

    private List<AdresseSuggereeResponse> depuisPhoton(JsonNode racine, String paysNorm) {
        List<AdresseSuggereeResponse> sorties = new ArrayList<>();
        JsonNode features = racine == null ? null : racine.get("features");
        if (features == null || !features.isArray()) {
            return sorties;
        }
        for (JsonNode f : features) {
            JsonNode geom = f.get("geometry");
            JsonNode props = f.get("properties");
            if (geom == null || props == null) {
                continue;
            }
            JsonNode coords = geom.get("coordinates");
            if (coords == null || !coords.isArray() || coords.size() < 2) {
                continue;
            }
            double lng = coords.get(0).asDouble();
            double lat = coords.get(1).asDouble();

            String codePays = texte(props, "countrycode");
            if (paysNorm != null && codePays != null && !paysNorm.equalsIgnoreCase(codePays)) {
                continue;
            }
            String libelle = premierNonVide(
                    texte(props, "name"),
                    joindre(texte(props, "housenumber"), texte(props, "street")),
                    texte(props, "street"),
                    texte(props, "city"),
                    texte(props, "district"));
            if (libelle == null) {
                continue;
            }
            String detail = joindreVirgule(
                    texte(props, "district"),
                    texte(props, "city"),
                    texte(props, "state"),
                    texte(props, "country"));
            String type = premierNonVide(texte(props, "osm_value"), texte(props, "type"));
            sorties.add(new AdresseSuggereeResponse(libelle, detail, lat, lng, type));
        }
        return sorties;
    }

    // ------------------------------------------------------------------
    // MapTiler — FeatureCollection, [lng, lat], props {text, place_name, ...}
    // ------------------------------------------------------------------

    private URI uriMaptiler(String requete, String paysNorm, Double biaisLat, Double biaisLng, String lang) {
        // Le texte fait partie du chemin : /geocoding/{query}.json
        String base = "https://api.maptiler.com/geocoding/" + requete + ".json";
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(base)
                .queryParam("key", maptilerCle)
                .queryParam("language", lang)
                .queryParam("limit", Math.max(limite, 1))
                .queryParam("autocomplete", true);
        if (paysNorm != null) {
            b.queryParam("country", paysNorm.toLowerCase());
        }
        if (biaisLat != null && biaisLng != null) {
            b.queryParam("proximity", biaisLng + "," + biaisLat);
        }
        return b.encode().build().toUri();
    }

    private List<AdresseSuggereeResponse> depuisMaptiler(JsonNode racine, String paysNorm) {
        List<AdresseSuggereeResponse> sorties = new ArrayList<>();
        JsonNode features = racine == null ? null : racine.get("features");
        if (features == null || !features.isArray()) {
            return sorties;
        }
        for (JsonNode f : features) {
            JsonNode geom = f.get("geometry");
            JsonNode coords = geom == null ? null : geom.get("coordinates");
            if (coords == null || !coords.isArray() || coords.size() < 2) {
                continue;
            }
            double lng = coords.get(0).asDouble();
            double lat = coords.get(1).asDouble();

            // Filtre pays : via properties.country_code ou le contexte, quand présent.
            if (paysNorm != null) {
                String cc = texte(f, "country_code");
                JsonNode props = f.get("properties");
                if (cc == null && props != null) {
                    cc = texte(props, "country_code");
                }
                if (cc != null && !paysNorm.equalsIgnoreCase(cc)) {
                    continue;
                }
            }
            String libelle = premierNonVide(texte(f, "text"), texte(f, "place_name"));
            if (libelle == null) {
                continue;
            }
            String detail = texte(f, "place_name");
            if (detail != null && detail.equals(libelle)) {
                detail = null;
            }
            String type = typePremier(f.get("place_type"));
            sorties.add(new AdresseSuggereeResponse(libelle, detail, lat, lng, type));
        }
        return sorties;
    }

    // ------------------------------------------------------------------
    // Google Geocoding — results[], geometry.location {lat,lng}
    // ------------------------------------------------------------------

    private URI uriGoogle(String requete, String paysNorm, String lang) {
        UriComponentsBuilder b = UriComponentsBuilder
                .fromUriString("https://maps.googleapis.com/maps/api/geocode/json")
                .queryParam("address", requete)
                .queryParam("language", lang)
                .queryParam("key", googleCle);
        if (paysNorm != null) {
            b.queryParam("components", "country:" + paysNorm);
        }
        return b.encode().build().toUri();
    }

    private List<AdresseSuggereeResponse> depuisGoogle(JsonNode racine) {
        List<AdresseSuggereeResponse> sorties = new ArrayList<>();
        JsonNode results = racine == null ? null : racine.get("results");
        if (results == null || !results.isArray()) {
            return sorties;
        }
        int max = Math.max(limite, 1);
        for (JsonNode r : results) {
            if (sorties.size() >= max) {
                break;
            }
            JsonNode loc = r.path("geometry").path("location");
            if (loc.isMissingNode() || loc.get("lat") == null || loc.get("lng") == null) {
                continue;
            }
            double lat = loc.get("lat").asDouble();
            double lng = loc.get("lng").asDouble();
            String adresse = texte(r, "formatted_address");
            if (adresse == null) {
                continue;
            }
            // Libellé = premier segment de l'adresse formatée ; détail = le reste.
            int virgule = adresse.indexOf(',');
            String libelle = virgule > 0 ? adresse.substring(0, virgule).trim() : adresse;
            String detail = virgule > 0 ? adresse.substring(virgule + 1).trim() : null;
            String type = typePremier(r.get("types"));
            sorties.add(new AdresseSuggereeResponse(libelle, detail, lat, lng, type));
        }
        return sorties;
    }

    // ------------------------------------------------------------------
    // Utilitaires communs
    // ------------------------------------------------------------------

    private static String typePremier(JsonNode tableau) {
        if (tableau == null || !tableau.isArray() || tableau.isEmpty()) {
            return null;
        }
        String s = tableau.get(0).asString();
        return (s == null || s.isBlank()) ? null : s;
    }

    private static String texte(JsonNode n, String champ) {
        if (n == null) {
            return null;
        }
        JsonNode v = n.get(champ);
        if (v == null || v.isNull()) {
            return null;
        }
        String s = v.asString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String premierNonVide(String... valeurs) {
        for (String v : valeurs) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    private static String joindre(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + ' ' + b;
    }

    private static String joindreVirgule(String... valeurs) {
        StringBuilder sb = new StringBuilder();
        for (String v : valeurs) {
            if (v == null || v.isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(v);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    // ------------------------------------------------------------------
    // Cache borné et daté
    // ------------------------------------------------------------------

    private void poser(String cle, List<AdresseSuggereeResponse> valeur) {
        if (cache.size() >= tailleMaxCache) {
            Instant limiteAge = Instant.now().minus(ttlCache);
            cache.entrySet().removeIf(e -> e.getValue().pose().isBefore(limiteAge));
            if (cache.size() >= tailleMaxCache) {
                cache.clear();
            }
        }
        cache.put(cle, new Entree(valeur, Instant.now()));
    }

    private Entree depuisCache(String cle) {
        Entree e = cache.get(cle);
        if (e == null) {
            return null;
        }
        if (e.pose().isBefore(Instant.now().minus(ttlCache))) {
            cache.remove(cle);
            return null;
        }
        return e;
    }

    private record Entree(List<AdresseSuggereeResponse> valeur, Instant pose) {
    }
}
