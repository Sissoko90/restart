package com.restart.delivery_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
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
 * Kafka pour delivery-service (reactor-kafka).
 *
 * <p>delivery <b>consomme</b> {@code order.paid} (crée la livraison, idempotent
 * via inbox) et {@code user.erasure.requested} (RGPD). Il <b>publie</b> via un
 * OUTBOX relayé ({@code outboxKafkaSender}) — pour que l'émission d'un événement
 * (statut de livraison → notification acheteur) soit fiable, écrite dans la même
 * transaction que le changement d'état. L'accusé d'effacement part directement
 * ({@code erasureKafkaSender}), comme dans les autres services.
 *
 * <p>Réglages identiques aux autres services : acks=all + idempotence sur les
 * producteurs, acquittement MANUEL côté consommateur (on ne traite qu'une fois
 * l'effet réalisé).
 */
@Configuration
public class ReactiveKafkaConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id:delivery-service}")
    private String groupId;

    @Bean
    public Map<String, Object> kafkaConsumerProps() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        // Acquittement manuel : un message n'est traité qu'une fois son effet réalisé.
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        return props;
    }

    /** Accusés d'effacement RGPD (émis directement, hors outbox). */
    @Bean
    public KafkaSender<String, String> erasureKafkaSender() {
        return KafkaSender.create(SenderOptions.create(producerProps()));
    }

    /** Relais de l'outbox : publie les événements delivery sur leur topic. */
    @Bean
    public KafkaSender<String, String> outboxKafkaSender() {
        return KafkaSender.create(SenderOptions.create(producerProps()));
    }

    /**
     * Demandes de notification (code OTP de remise → acheteur). Publication
     * directe best-effort : une notification ne doit jamais faire échouer la
     * transition qui l'a déclenchée (même discipline qu'order-service).
     */
    @Bean
    public KafkaSender<String, String> notificationKafkaSender() {
        return KafkaSender.create(SenderOptions.create(producerProps()));
    }

    private Map<String, Object> producerProps() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        return props;
    }

    /**
     * Repli lorsque l'auto-configuration Jackson n'est pas active (test allégé).
     * En fonctionnement normal, Spring Boot fournit déjà cet objet.
     */
    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper deliveryKafkaObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
