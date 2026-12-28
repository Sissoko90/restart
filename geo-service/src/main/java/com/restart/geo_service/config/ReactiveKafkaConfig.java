package com.restart.geo_service.config;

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
 * Kafka pour geo-service (reactor-kafka).
 *
 * <p>geo n'a qu'UN besoin de messagerie : l'effacement RGPD. Il <b>consomme</b>
 * {@code user.erasure.requested} (supprime le carnet d'adresses de la personne)
 * et <b>publie</b> l'accusé {@code user.erasure.completed}. Pas d'outbox : geo
 * n'émet aucun événement métier, seulement cet accusé, best-effort direct.
 *
 * <p>Réglages alignés sur les autres services : producteur {@code acks=all} +
 * idempotence, consommateur à acquittement MANUEL (on n'acquitte qu'après avoir
 * réellement effacé).
 */
@Configuration
public class ReactiveKafkaConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id:geo-service}")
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

    /** Accusés d'effacement RGPD (émis directement). */
    @Bean
    public KafkaSender<String, String> erasureKafkaSender() {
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
    public ObjectMapper geoKafkaObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
