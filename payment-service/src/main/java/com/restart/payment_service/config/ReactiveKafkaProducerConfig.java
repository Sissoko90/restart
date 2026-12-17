package com.restart.payment_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderOptions;

import java.util.HashMap;
import java.util.Map;

/**
 * Producteur Kafka réactif de payment-service.
 *
 * <p>payment-service ne publiait rien jusqu'ici. L'intégration order ↔ payment
 * introduit un besoin : prévenir du statut terminal d'un paiement, SANS connaître
 * le consommateur. Le contrat est générique
 * ({@link com.restart.commons.paiement.PaiementStatutEvent}) et payment-service
 * reste agnostique au domaine — il émet, il n'appelle personne.
 *
 * <p>Mêmes réglages que le producteur d'accusés d'effacement de user-service :
 * la sérialisation JSON est faite par l'émetteur (chaîne), les écritures sont
 * idempotentes et confirmées par toutes les répliques.
 */
@Configuration
public class ReactiveKafkaProducerConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Bean
    public KafkaSender<String, String> paiementKafkaSender() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        // Les valeurs sont sérialisées en JSON par l'appelant : StringSerializer
        // suffit, comme pour les événements d'effacement.
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);

        // Un statut de paiement perdu laisserait une commande bloquée en
        // A_PAYER alors que l'argent est encaissé : on exige la confirmation de
        // toutes les répliques, et l'idempotence contre les doublons de rejeu.
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.RETRIES_CONFIG, 3);

        return KafkaSender.create(SenderOptions.create(props));
    }

    /**
     * Repli lorsque l'auto-configuration Jackson n'est pas active (contexte de
     * test allégé). En fonctionnement normal, Spring Boot fournit déjà cet objet
     * et cette déclaration s'efface devant lui.
     */
    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper paiementObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
