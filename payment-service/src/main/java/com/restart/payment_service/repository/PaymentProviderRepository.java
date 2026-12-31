package com.restart.payment_service.repository;

import com.restart.payment_service.entity.PaymentProvider;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Repository
public interface PaymentProviderRepository extends ReactiveCrudRepository<PaymentProvider, String> {

    Flux<PaymentProvider> findAllByOrderByOrdreAsc();

    Flux<PaymentProvider> findAllByActifTrueOrderByOrdreAsc();

    Mono<PaymentProvider> findByDefautTrue();
}
