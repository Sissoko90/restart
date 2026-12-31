package com.restart.commons.plateforme;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certaines clefs de configuration DOIVENT exister a un chemin precis.
 *
 * <h2>Le defaut que ce garde-fou ferme</h2>
 *
 * {@link ConfigurationYamlLisibleTest} verifie qu'un fichier se CHARGE ; il ne
 * verifie pas que les bonnes clefs sont la. Or une clef peut etre deplacee ou
 * renommee en restant parfaitement lisible : il a suffi d'effacer la ligne
 * {@code pseudonymisation:} pour que {@code analytics.pseudonymisation.secret}
 * devienne {@code analytics.secret}. Le fichier reste du YAML valide, mais le
 * {@code @Value("${analytics.pseudonymisation.secret:}")} retombe sur son defaut
 * vide — et, le secret devenu absent, soit le service refuse de demarrer (ici,
 * grace au fail-closed), soit, pour une clef sans garde, il tourne mal configure
 * en silence.
 *
 * <p>Ce test ancre les chemins de clefs qu'on ne peut pas se permettre de
 * perdre : il echoue si l'un d'eux disparait, quel que soit l'etat (par ex. une
 * valeur {@code ${VAR:}} vide est acceptable — c'est la CLEF qui doit exister).
 */
@DisplayName("Configuration YAML — les clefs critiques existent au bon chemin")
class ClesDeConfigurationCritiquesTest {

    /**
     * Les chemins de clefs a ne pas perdre : {@code fichier -> chemin pointe}.
     *
     * <p>On verifie la PRESENCE de la clef, pas sa valeur : {@code ${VAR:}} (vide,
     * fail-closed) est un etat legitime. Ajouter une entree ici, c'est declarer
     * « cette clef ne doit pas disparaitre silencieusement ».
     */
    private static final List<CleCritique> CLEFS = List.of(
            new CleCritique("config-repo/dev/analytics-service-dev.yml",
                    "analytics.pseudonymisation.secret"));

    @Test
    @DisplayName("chaque clef critique est presente a son chemin")
    void chaqueClefCritiquePresente() throws IOException {
        Path racine = racineDuDepot();
        List<String> manquantes = new ArrayList<>();

        for (CleCritique cle : CLEFS) {
            Path fichier = racine.resolve(cle.fichier());
            assertThat(fichier)
                    .withFailMessage("Fichier de configuration introuvable : %s", cle.fichier())
                    .exists();
            Object racineYaml = commeSpring().load(Files.readString(fichier));
            if (!cheminPresent(racineYaml, cle.chemin().split("\\."))) {
                manquantes.add(cle.fichier() + " -> " + cle.chemin());
            }
        }

        assertThat(manquantes)
                .withFailMessage("""
                        Ces clefs de configuration critiques ont disparu de leur chemin :

                        %s

                        Une clef deplacee ou renommee reste du YAML valide, mais le \
                        @Value qui la lit retombe sur son defaut. Pour un secret, c'est \
                        un refus de demarrage (fail-closed) ou, pire, un service mal \
                        configure en silence. Restaurer la clef a son chemin exact.""",
                        String.join("\n", manquantes.stream().map(m -> "  - " + m).toList()))
                .isEmpty();
    }

    /** Descend le chemin pointe dans l'arbre YAML ; faux des qu'un maillon manque. */
    @SuppressWarnings("unchecked")
    private static boolean cheminPresent(Object noeud, String[] segments) {
        Object courant = noeud;
        for (String segment : segments) {
            if (!(courant instanceof Map<?, ?> map) || !map.containsKey(segment)) {
                return false;
            }
            courant = ((Map<String, Object>) map).get(segment);
        }
        return true;
    }

    private static Yaml commeSpring() {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(options));
    }

    private static Path racineDuDepot() {
        Path courant = Path.of("").toAbsolutePath();
        for (int i = 0; i < 5 && courant != null; i++) {
            if (Files.exists(courant.resolve("docker-compose-minimal.yml"))) {
                return courant;
            }
            courant = courant.getParent();
        }
        throw new AssertionError(
                "Racine du depot introuvable depuis " + Path.of("").toAbsolutePath());
    }

    /** Une clef a ne pas perdre : le fichier (relatif a la racine) et son chemin pointe. */
    private record CleCritique(String fichier, String chemin) {
    }
}
