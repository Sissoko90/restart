package com.restart.analytics_service.aggregation;

import com.restart.analytics_service.client.ClientProjectionMarket;
import com.restart.analytics_service.client.ClientProjectionMarket.ProjectionCategories;
import com.restart.analytics_service.entities.EvenementAnalytique;
import com.restart.analytics_service.repository.EvenementAnalytiqueRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveZSetOperations;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * L'agregation de popularite pondere par type et ne classe que ce qui a un
 * produit.
 *
 * <h2>Ce que ces tests fixent</h2>
 *
 * Le score d'un produit n'est pas un simple comptage : un ajout panier (3) pese
 * plus qu'un clic reco (2), lui-meme plus qu'une vue (1), et une recherche (0,5)
 * sans produit ne classe rien. Ces poids sont la DEFINITION de la popularite ;
 * les changer en silence fausserait toutes les reco. On exerce donc un cycle
 * complet ({@code calculer()}) sur des evenements simules et on inspecte les
 * scores effectivement ecrits dans le ZSET Redis.
 *
 * <h2>Pourquoi mocker Redis</h2>
 *
 * Le job ne rend pas ses scores : il les ECRIT. On capture les appels
 * {@code opsForZSet().add(cle, membre, score)} — c'est la seule facon de voir le
 * resultat de l'agregation, et accessoirement de verifier qu'un classement vide
 * efface la cle au lieu d'ecrire du vide.
 */
class CalculPopulariteJobTest {

    private final EvenementAnalytiqueRepository evenements =
            mock(EvenementAnalytiqueRepository.class);
    private final ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ReactiveZSetOperations<String, String> zset = mock(ReactiveZSetOperations.class);
    private final ClientProjectionMarket projection = mock(ClientProjectionMarket.class);

    // fenetre 168 h, taille max 100, ttl 120 min, 200 dimensions, 600 produits
    // categorises (defauts de prod).
    private final CalculPopulariteJob job =
            new CalculPopulariteJob(evenements, redis, projection, 168, 100, 120, 200, 600, 200);

    /**
     * Redis + market mocques pour un cycle qui ecrit. market est JOIGNABLE et
     * declare EXISTANTS tous les candidats soumis (aucun forge dans ces tests),
     * sans categorie par defaut : les tests qui exercent la categorie la stubbent.
     */
    private void stubRedisEtMarket() {
        when(redis.opsForZSet()).thenReturn(zset);
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(zset.add(anyString(), anyString(), any(Double.class))).thenReturn(Mono.just(true));
        when(projection.categoriesParIds(anyList())).thenAnswer(invocation -> {
            List<UUID> ids = invocation.getArgument(0);
            return Mono.just(new ProjectionCategories(true, new HashSet<>(ids), Map.of()));
        });
    }

    private static EvenementAnalytique evt(String type, UUID produit, UUID categorie, String zone) {
        EvenementAnalytique e = new EvenementAnalytique();
        e.setType(type);
        e.setProduitId(produit);
        e.setCategorieId(categorie);
        e.setZone(zone);
        e.setOccurredAt(LocalDateTime.now());
        return e;
    }

    private static EvenementAnalytique evtSujet(String type, UUID produit, String sujet) {
        return evtSujetZone(type, produit, sujet, "bamako");
    }

    private static EvenementAnalytique evtSujetZone(String type, UUID produit, String sujet, String zone) {
        EvenementAnalytique e = evt(type, produit, null, zone);
        e.setSujetPseudonyme(sujet);
        return e;
    }

    /** Evenement ANONYME (pas de pseudonyme) rattache a une session cliente. */
    private static EvenementAnalytique evtSession(String type, UUID produit, String session, String zone) {
        EvenementAnalytique e = evt(type, produit, null, zone);
        e.setSessionId(session);
        return e;
    }

    /** Evenement ANONYME sans aucune identite (ni pseudonyme, ni session). */
    private static EvenementAnalytique evtAnonyme(String type, UUID produit, String zone) {
        return evt(type, produit, null, zone);
    }

    /** Projection market JOIGNABLE : le produit existe et porte la categorie donnee. */
    private static ProjectionCategories projectionAvecCategorie(UUID produit, UUID categorie) {
        return new ProjectionCategories(true, Set.of(produit), Map.of(produit, categorie));
    }

    @Test
    @DisplayName("les poids s'additionnent par produit ; une recherche sans produit ne classe rien")
    void ponderationEtFiltre() {
        UUID populaire = UUID.randomUUID();   // 1 panier (3) + 1 vue (1) = 4
        UUID discret = UUID.randomUUID();      // 1 clic reco (2) = 2
        UUID categorie = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evt("ProductAddedToCart", populaire, categorie, "bamako"),
                        evt("ProductViewed", populaire, categorie, "bamako"),
                        evt("RecommendationClicked", discret, categorie, "bamako"),
                        // Sans produit : ne doit rien classer (SearchNoResults pur).
                        evt("SearchNoResults", null, null, "bamako")));

        stubRedisEtMarket();

        StepVerifier.create(job.calculer()).verifyComplete();

        // On reconstitue le classement GLOBAL depuis les appels captures.
        Map<String, Double> scoresGlobaux = scoresEcrits("populaire:global");
        assertThat(scoresGlobaux)
                .withFailMessage("""
                        Scores globaux ecrits : %s

                        Attendu : le produit avec panier+vue a 4,0 et le produit \
                        avec un clic reco a 2,0. Si les poids ont change (panier=3, \
                        clic=2, vue=1), toutes les reco sont faussees.""", scoresGlobaux)
                .containsEntry(populaire.toString(), 4.0)
                .containsEntry(discret.toString(), 2.0);

        // Le ZSET global n'a donc QUE deux membres : la recherche sans produit
        // n'a rien ajoute.
        assertThat(scoresGlobaux)
                .withFailMessage("Un evenement sans produit a ete classe : %s", scoresGlobaux)
                .hasSize(2);
    }

    @Test
    @DisplayName("dédup par sujet : répéter le même événement ne compte qu'une fois")
    void dedupParSujet() {
        UUID produit = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtSujet("ProductViewed", produit, "sujet-A"),   // +1 (poids vue)
                        evtSujet("ProductViewed", produit, "sujet-A"),   // doublon A -> 0
                        evtSujet("ProductViewed", produit, "sujet-A"),   // doublon A -> 0
                        evtSujet("ProductViewed", produit, "sujet-B")));  // +1 (autre sujet)

        stubRedisEtMarket();

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Score global du produit : %s

                        Attendu 2,0 : le sujet A ne compte qu'UNE vue malgré trois \
                        événements, plus une vue du sujet B. Sans dédup par sujet, un \
                        seul compte répéterait l'événement pour gonfler le score (ici 4,0).""", scores)
                .containsEntry(produit.toString(), 2.0);
    }

    @Test
    @DisplayName("même sujet, types différents : chaque type compte une fois, avec son poids")
    void memeSujetTypesDifferents() {
        UUID produit = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtSujet("ProductViewed", produit, "sujet-A"),        // +1
                        evtSujet("ProductAddedToCart", produit, "sujet-A"),   // +3 (type distinct)
                        evtSujet("ProductAddedToCart", produit, "sujet-A"))); // doublon -> 0

        stubRedisEtMarket();

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("Score attendu 4,0 (vue 1 + panier 3, chacun une fois) : %s", scores)
                .containsEntry(produit.toString(), 4.0);
    }

    @Test
    @DisplayName("éviction par sujets distincts : une zone à un seul sujet ne chasse pas une zone suivie")
    void evictionParSujetsDistincts() {
        // Plafond 1 dimension. zoneReelle : 3 sujets distincts (score 3).
        // zoneFake : UN sujet qui gonfle son score sur 5 produits (score 15).
        // Classer par score garderait zoneFake ; par sujets distincts, zoneReelle
        // (3 > 1) survit et zoneFake est évincée.
        CalculPopulariteJob plafonne =
                new CalculPopulariteJob(evenements, redis, projection, 168, 100, 120, 1, 600, 200);
        UUID produitReel = UUID.randomUUID();

        java.util.List<EvenementAnalytique> flux = new java.util.ArrayList<>();
        flux.add(evtSujetZone("ProductViewed", produitReel, "s1", "zoneReelle"));
        flux.add(evtSujetZone("ProductViewed", produitReel, "s2", "zoneReelle"));
        flux.add(evtSujetZone("ProductViewed", produitReel, "s3", "zoneReelle"));
        for (int i = 0; i < 5; i++) {
            flux.add(evtSujetZone("ProductAddedToCart", UUID.randomUUID(), "fraudeur", "zoneFake"));
        }

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.fromIterable(flux));
        stubRedisEtMarket();

        StepVerifier.create(plafonne.calculer()).verifyComplete();

        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), anyString(), any(Double.class));
        java.util.List<String> zonesEcrites = cles.getAllValues().stream()
                .filter(c -> c.startsWith("populaire:zone:"))
                .distinct()
                .toList();
        assertThat(zonesEcrites)
                .withFailMessage("""
                        Zones écrites : %s

                        Avec plafond=1, seule la zone suivie par le plus de sujets DISTINCTS \
                        doit survivre. zoneReelle (3 sujets) doit être gardée et zoneFake \
                        (1 sujet, gros score) évincée — sinon le classement par score \
                        laisse un fraudeur chasser une vraie zone.""", zonesEcrites)
                .containsExactly("populaire:zone:zoneReelle");
    }

    @Test
    @DisplayName("le nombre de classements par zone est plafonne (max-dimensions)")
    void capDesDimensions() {
        // Un job plafonne a 2 dimensions, nourri de 3 zones distinctes : une seule
        // doit etre ecartee. Sans cap, un flot de zones clientes creerait autant de
        // cles Redis.
        CalculPopulariteJob plafonne =
                new CalculPopulariteJob(evenements, redis, projection, 168, 100, 120, 2, 600, 200);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evt("ProductAddedToCart", p1, null, "zoneA"),
                        evt("ProductAddedToCart", p2, null, "zoneB"),
                        evt("ProductViewed", p3, null, "zoneC")));

        stubRedisEtMarket();

        StepVerifier.create(plafonne.calculer()).verifyComplete();

        // On compte les cles de zone DISTINCTES effectivement ecrites.
        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), anyString(), any(Double.class));
        long clesZone = cles.getAllValues().stream()
                .filter(c -> c.startsWith("populaire:zone:"))
                .distinct()
                .count();
        assertThat(clesZone)
                .withFailMessage("""
                        %d classements de zone ecrits (plafond = 2).

                        La zone vient des evenements clients : sans plafond, un flot \
                        de valeurs distinctes creerait autant de cles Redis.""", clesZone)
                .isLessThanOrEqualTo(2);
    }

    @Test
    @DisplayName("la catégorie d'un classement vient du produit (market), pas de l'événement")
    void categorieDeriveeDuProduit() {
        UUID produit = UUID.randomUUID();
        UUID catReelle = UUID.randomUUID();
        UUID catForgee = UUID.randomUUID();

        // L'événement porte une catégorie FORGÉE ; le job ne doit pas la lire.
        EvenementAnalytique e = evt("ProductViewed", produit, catForgee, "bamako");
        e.setSujetPseudonyme("sujet-A");
        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(e));

        when(redis.opsForZSet()).thenReturn(zset);
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(zset.add(anyString(), anyString(), any(Double.class))).thenReturn(Mono.just(true));
        // market attribue au produit sa VRAIE catégorie.
        when(projection.categoriesParIds(anyList()))
                .thenReturn(Mono.just(projectionAvecCategorie(produit, catReelle)));

        StepVerifier.create(job.calculer()).verifyComplete();

        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), anyString(), any(Double.class));
        List<String> clesCategorie = cles.getAllValues().stream()
                .filter(c -> c.startsWith("populaire:cat:"))
                .distinct()
                .toList();
        assertThat(clesCategorie)
                .withFailMessage("""
                        Clés catégorie écrites : %s

                        Le classement doit être écrit sous la catégorie RÉELLE du produit \
                        (market), pas sous celle, forgée, de l'événement. Sinon un client \
                        peut ranger un produit dans n'importe quelle catégorie.""", clesCategorie)
                .containsExactly("populaire:cat:" + catReelle);
    }

    @Test
    @DisplayName("anonyme sans session : répétitions effondrées en une seule contribution")
    void anonymeSansSessionEffondre() {
        UUID produit = UUID.randomUUID();

        // Quatre vues anonymes SANS session du même produit : faute d'identité, on
        // ne distingue pas un rejeu d'un nouveau visiteur. Elles s'effondrent donc
        // en UNE contribution (score = poids vue = 1,0) au lieu de 4,0.
        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtAnonyme("ProductViewed", produit, "bamako"),
                        evtAnonyme("ProductViewed", produit, "bamako"),
                        evtAnonyme("ProductViewed", produit, "bamako"),
                        evtAnonyme("ProductViewed", produit, "bamako")));

        stubRedisEtMarket();

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Score global du produit : %s

                        Attendu 1,0 : sans identité (ni pseudonyme, ni session), les \
                        événements anonymes s'effondrent en une seule contribution par \
                        (produit, type). Sinon un visiteur anonyme gonfle un score en \
                        rechargeant la page (ici 4,0).""", scores)
                .containsEntry(produit.toString(), 1.0);
    }

    @Test
    @DisplayName("anonyme par session : chaque session compte une fois, les rejeux d'une session non")
    void anonymeParSessionCompteUneFois() {
        UUID produit = UUID.randomUUID();

        // Session s1 vue deux fois (rejeu -> 1), session s2 vue une fois (1).
        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtSession("ProductViewed", produit, "s1", "bamako"),
                        evtSession("ProductViewed", produit, "s1", "bamako"),   // rejeu s1 -> 0
                        evtSession("ProductViewed", produit, "s2", "bamako")));

        stubRedisEtMarket();

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Score global du produit : %s

                        Attendu 2,0 : la session sert d'identité de dédup pour l'anonyme. \
                        s1 ne compte qu'une vue malgré deux événements, plus une vue de s2.""", scores)
                .containsEntry(produit.toString(), 2.0);
    }

    @Test
    @DisplayName("anonyme sans session : ne compte comme aucun sujet distinct (n'évince pas une zone suivie)")
    void anonymeSansSessionPasDeSujetDistinct() {
        // Plafond 1 dimension. zoneReelle : 2 sujets pseudonymes distincts.
        // zoneAnon : un flot d'anonymes SANS session sur 5 produits — gros score,
        // mais zéro sujet distinct. zoneReelle (2 > 0) doit survivre.
        CalculPopulariteJob plafonne =
                new CalculPopulariteJob(evenements, redis, projection, 168, 100, 120, 1, 600, 200);
        UUID produitReel = UUID.randomUUID();

        java.util.List<EvenementAnalytique> flux = new java.util.ArrayList<>();
        flux.add(evtSujetZone("ProductViewed", produitReel, "s1", "zoneReelle"));
        flux.add(evtSujetZone("ProductViewed", produitReel, "s2", "zoneReelle"));
        for (int i = 0; i < 5; i++) {
            flux.add(evtAnonyme("ProductAddedToCart", UUID.randomUUID(), "zoneAnon"));
        }

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.fromIterable(flux));
        stubRedisEtMarket();

        StepVerifier.create(plafonne.calculer()).verifyComplete();

        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), anyString(), any(Double.class));
        java.util.List<String> zonesEcrites = cles.getAllValues().stream()
                .filter(c -> c.startsWith("populaire:zone:"))
                .distinct()
                .toList();
        assertThat(zonesEcrites)
                .withFailMessage("""
                        Zones écrites : %s

                        zoneAnon n'a que des anonymes sans session : zéro sujet distinct, \
                        donc elle ne doit pas évincer zoneReelle (2 sujets). Sinon l'anonyme \
                        non identifiable chasse une zone réellement suivie.""", zonesEcrites)
                .containsExactly("populaire:zone:zoneReelle");
    }

    @Test
    @DisplayName("plafond par sujet : un compte ne pousse qu'un nombre borné de produits distincts")
    void plafondProduitsParSujet() {
        // cap = 2 produits distincts par identite.
        CalculPopulariteJob plafonne =
                new CalculPopulariteJob(evenements, redis, projection, 168, 100, 120, 200, 600, 2);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtSujet("ProductViewed", p1, "sujet-A"),
                        evtSujet("ProductViewed", p2, "sujet-A"),
                        // 3e produit distinct du MEME sujet : ignore (plafond atteint).
                        evtSujet("ProductViewed", p3, "sujet-A")));

        stubRedisEtMarket();

        StepVerifier.create(plafonne.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Scores globaux : %s

                        Avec un plafond de 2 produits par sujet, le 3e produit distinct du \
                        même compte doit être ignoré. Sinon un seul compte injecte autant \
                        de produits qu'il veut (forgés compris) dans le set de candidats.""", scores)
                .hasSize(2)
                .containsKeys(p1.toString(), p2.toString());
    }

    @Test
    @DisplayName("identifiant forgé : un produit inexistant chez market est écarté du classement")
    void identifiantForgeEcarte() {
        UUID reel = UUID.randomUUID();
        UUID forge = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(
                        evtSujet("ProductViewed", reel, "sujet-A"),
                        evtSujet("ProductAddedToCart", forge, "sujet-A")));

        when(redis.opsForZSet()).thenReturn(zset);
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(zset.add(anyString(), anyString(), any(Double.class))).thenReturn(Mono.just(true));
        // market JOIGNABLE : seul le produit réel existe ; le forgé est absent.
        when(projection.categoriesParIds(anyList()))
                .thenReturn(Mono.just(new ProjectionCategories(true, Set.of(reel), Map.of())));

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Scores globaux : %s

                        Le produit forgé (inexistant chez market) ne doit PAS être classé, \
                        même avec un gros score : il n'est pas rendu par la projection \
                        d'existence. Seul le produit réel reste.""", scores)
                .containsOnlyKeys(reel.toString())
                .containsEntry(reel.toString(), 1.0);
    }

    @Test
    @DisplayName("market injoignable : les classements ne sont pas vidés (repli), pas de catégorie")
    void marketInjoignableNeVidePas() {
        UUID produit = UUID.randomUUID();

        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.just(evtSujet("ProductViewed", produit, "sujet-A")));

        when(redis.opsForZSet()).thenReturn(zset);
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));
        when(redis.expire(anyString(), any(Duration.class))).thenReturn(Mono.just(true));
        when(zset.add(anyString(), anyString(), any(Double.class))).thenReturn(Mono.just(true));
        // market INDISPONIBLE : on ne peut pas valider l'existence ce cycle.
        when(projection.categoriesParIds(anyList()))
                .thenReturn(Mono.just(new ProjectionCategories(false, Set.of(), Map.of())));

        StepVerifier.create(job.calculer()).verifyComplete();

        Map<String, Double> scores = scoresEcrits("populaire:global");
        assertThat(scores)
                .withFailMessage("""
                        Scores globaux : %s

                        market injoignable ne doit pas VIDER le classement global \
                        (analytics n'est jamais critique) : on garde les candidats sans \
                        filtrer l'existence. La reco revalide la visibilité à la lecture.""", scores)
                .containsEntry(produit.toString(), 1.0);

        // Aucune clé catégorie quand market est injoignable (catégorie non dérivable).
        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), anyString(), any(Double.class));
        assertThat(cles.getAllValues().stream().filter(c -> c.startsWith("populaire:cat:")).toList())
                .withFailMessage("Une catégorie a été écrite alors que market est injoignable.")
                .isEmpty();
    }

    @Test
    @DisplayName("fenetre vide : la cle globale est effacee, jamais remplie de vide")
    void fenetreVideEffaceLaCle() {
        when(evenements.findByOccurredAtGreaterThanEqual(any(LocalDateTime.class)))
                .thenReturn(Flux.empty());
        when(redis.opsForZSet()).thenReturn(zset);
        when(redis.delete(anyString())).thenReturn(Mono.just(1L));

        StepVerifier.create(job.calculer()).verifyComplete();

        // Un classement vide EFFACE la cle (ancien classement perime), et n'ecrit
        // aucun membre : sinon la reco servirait un top obsolete indefiniment.
        verify(redis).delete(eq("populaire:global"));
        verify(zset, never()).add(anyString(), anyString(), any(Double.class));
    }

    /** Les scores effectivement ecrits dans une cle ZSET, lus depuis les mocks. */
    private Map<String, Double> scoresEcrits(String cle) {
        ArgumentCaptor<String> cles = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> membres = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Double> scores = ArgumentCaptor.forClass(Double.class);
        verify(zset, org.mockito.Mockito.atLeast(0))
                .add(cles.capture(), membres.capture(), scores.capture());

        Map<String, Double> resultat = new HashMap<>();
        for (int i = 0; i < cles.getAllValues().size(); i++) {
            if (cle.equals(cles.getAllValues().get(i))) {
                resultat.put(membres.getAllValues().get(i), scores.getAllValues().get(i));
            }
        }
        return resultat;
    }
}
