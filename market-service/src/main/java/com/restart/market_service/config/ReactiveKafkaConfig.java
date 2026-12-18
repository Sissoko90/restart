package com.restart.market_service.config;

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
 * Kafka pour market-service, introduit par l'effacement RGPD.
 *
 * <p>Ce service ne consommait aucun message. Il participe désormais à la saga
 * d'effacement : une boutique porte le contact personnel d'un vendeur (adresse,
 * téléphone, RCCM, NIF) et les avis portent du texte libre écrit par la personne.
 *
 * <p>Identique à la configuration des autres services, pour un comportement
 * d'effacement uniforme.
 */
@Configuration
public class ReactiveKafkaConfig {

    @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
    private String bootstrapServers;

    @Value("${spring.kafka.consumer.group-id:market-service}")
    private String groupId;

    @Bean
    public Map<String, Object> kafkaConsumerProps() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        // Acquittement manuel : un effacement n'est traité qu'une fois exécuté.
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        return props;
    }

    @Bean
    public KafkaSender<String, String> erasureKafkaSender() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        return KafkaSender.create(SenderOptions.create(props));
    }

    /**
     * Sender des DEMANDES DE NOTIFICATION (sujet {@code notification.demandee}).
     *
     * <p>La valeur part en JSON-string : le consommateur de notification-service
     * ({@code DemandeDeNotificationListener}) lit la valeur avec un
     * {@code StringDeserializer} puis {@code ObjectMapper.readValue(...,
     * DemandeDeNotification.class)}. Un {@code StringSerializer} suffit donc —
     * market n'a pas besoin de spring-kafka ni de JsonSerializer. On serialise
     * nous-memes dans {@code PublicateurDeNotificationMarket}.
     */
    @Bean
    public KafkaSender<String, String> notificationKafkaSender() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        return KafkaSender.create(SenderOptions.create(props));
    }

    /**
     * Repli lorsque l'auto-configuration Jackson n'est pas active (contexte de
     * test allégé). En fonctionnement normal, Spring Boot fournit déjà cet objet.
     */
    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper erasureObjectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }
}
