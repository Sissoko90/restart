package com.restart.delivery_service.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La garde anti-SSRF des URL de rappel. On vérifie avec des hôtes en IP LITTÉRALE
 * : {@code InetAddress.getAllByName} les résout hors-réseau (aucun DNS), donc le
 * test est déterministe et ne touche pas Internet.
 */
@DisplayName("ValidationUrlWebhook — refus des cibles non publiques (SSRF)")
class ValidationUrlWebhookTest {

    private final ValidationUrlWebhook validation = new ValidationUrlWebhook();

    @Test
    @DisplayName("une IP publique en https est autorisée")
    void ipPubliqueHttps() {
        assertThat(validation.estAutorisee("https://93.184.216.34/hook")).isTrue();
    }

    @Test
    @DisplayName("http (non chiffré) est refusé")
    void httpRefuse() {
        assertThat(validation.estAutorisee("http://93.184.216.34/hook")).isFalse();
    }

    @Test
    @DisplayName("un schéma non http(s) est refusé")
    void schemaExotiqueRefuse() {
        assertThat(validation.estAutorisee("ftp://93.184.216.34/hook")).isFalse();
        assertThat(validation.estAutorisee("file:///etc/passwd")).isFalse();
    }

    @Test
    @DisplayName("la boucle locale est refusée (IPv4 et IPv6)")
    void boucleLocaleRefusee() {
        assertThat(validation.estAutorisee("https://127.0.0.1/hook")).isFalse();
        assertThat(validation.estAutorisee("https://[::1]/hook")).isFalse();
    }

    @Test
    @DisplayName("les plages privées RFC 1918 sont refusées")
    void priveesRefusees() {
        assertThat(validation.estAutorisee("https://10.0.0.5/hook")).isFalse();
        assertThat(validation.estAutorisee("https://192.168.1.10/hook")).isFalse();
        assertThat(validation.estAutorisee("https://172.16.0.1/hook")).isFalse();
    }

    @Test
    @DisplayName("le point de métadonnées cloud (lien-local) est refusé")
    void metadataRefusee() {
        assertThat(validation.estAutorisee("https://169.254.169.254/latest/meta-data")).isFalse();
    }

    @Test
    @DisplayName("l'adresse « toutes interfaces » est refusée")
    void anyLocalRefusee() {
        assertThat(validation.estAutorisee("https://0.0.0.0/hook")).isFalse();
    }

    @Test
    @DisplayName("une adresse IPv6 unique-local (fc00::/7) est refusée")
    void uniqueLocalIPv6Refusee() {
        assertThat(validation.estAutorisee("https://[fc00::1]/hook")).isFalse();
        assertThat(validation.estAutorisee("https://[fd12:3456::1]/hook")).isFalse();
    }

    @Test
    @DisplayName("les plages non routables moins connues sont refusées (CGNAT, bancs d'essai, réservé, IETF, diffusion)")
    void plagesNonRoutablesRefusees() {
        assertThat(validation.estAutorisee("https://100.64.0.1/hook")).isFalse();   // 100.64/10 CGNAT
        assertThat(validation.estAutorisee("https://198.18.0.1/hook")).isFalse();   // 198.18/15 bancs d'essai
        assertThat(validation.estAutorisee("https://192.0.0.1/hook")).isFalse();    // 192.0.0.0/24 IETF
        assertThat(validation.estAutorisee("https://240.0.0.1/hook")).isFalse();    // 240/4 réservé
        assertThat(validation.estAutorisee("https://255.255.255.255/hook")).isFalse(); // diffusion limitée
    }

    @Test
    @DisplayName("une IPv6 embarquant une IPv4 interne est refusée (mappée et 6to4)")
    void ipv6EmbarquantIPv4InterneRefusee() throws Exception {
        // ::ffff:169.254.169.254 (IPv4-mappée vers le point de métadonnées)
        assertThat(validation.estInterdite(
                InetAddress.getByName("::ffff:169.254.169.254"))).isTrue();

        // 6to4 2002::/16 embarquant 10.0.0.1 (octets 2..5) : construit à la main,
        // car getByName normaliserait une forme mappée en IPv4 mais pas le 6to4.
        byte[] sixToFour = new byte[16];
        sixToFour[0] = 0x20;
        sixToFour[1] = 0x02;
        sixToFour[2] = 10;   // 10.0.0.1
        sixToFour[3] = 0;
        sixToFour[4] = 0;
        sixToFour[5] = 1;
        assertThat(validation.estInterdite(InetAddress.getByAddress(sixToFour))).isTrue();
    }

    @Test
    @DisplayName("une IPv6 unicast global publique est autorisée")
    void ipv6GlobalAutorisee() throws Exception {
        assertThat(validation.estInterdite(InetAddress.getByName("2606:4700:4700::1111"))).isFalse();
    }

    @Test
    @DisplayName("une entrée vide ou malformée est refusée")
    void videOuMalformee() {
        assertThat(validation.estAutorisee(null)).isFalse();
        assertThat(validation.estAutorisee("   ")).isFalse();
        assertThat(validation.estAutorisee("pas une url")).isFalse();
        assertThat(validation.estAutorisee("https://")).isFalse();
    }
}
