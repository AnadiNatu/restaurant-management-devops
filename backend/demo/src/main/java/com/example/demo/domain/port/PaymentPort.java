package com.example.demo.domain.port;


import com.example.demo.domain.model.Payment;

import java.util.Optional;

public interface PaymentPort {
    Payment save(Payment payment);
    Optional<Payment> findLatestByOrderId(Long orderId);
    Optional<Payment> findByProviderLinkId(String providerLinkId);

}