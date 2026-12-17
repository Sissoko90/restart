package com.restart.payment_service.repository;

import com.restart.payment_service.entity.Payment;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

import java.util.UUID;

@Repository
public interface PaymentRepository extends ReactiveCrudRepository<Payment, UUID> {

    Mono<Payment> findByReferenceUnique(String referenceUnique);

    /** Pour le webhook Orange : retrouver le paiement par son notif_token. */
    Mono<Payment> findByNotifToken(String notifToken);
}
